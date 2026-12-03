package com.questshopper;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;
import javax.inject.Inject;
import javax.swing.SwingUtilities;
import lombok.extern.slf4j.Slf4j;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.api.Item;
import net.runelite.api.Player;
import net.runelite.api.Quest;
import net.runelite.api.QuestState;
import net.runelite.api.Skill;
import net.runelite.api.WorldType;
import net.runelite.api.coords.WorldPoint;
import net.runelite.api.events.GameStateChanged;
import net.runelite.api.events.GameTick;
import net.runelite.api.events.ItemContainerChanged;
import net.runelite.api.gameval.InventoryID;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.eventbus.EventBus;
import net.runelite.client.eventbus.Subscribe;
import net.runelite.client.events.PluginMessage;
import net.runelite.client.game.ItemManager;
import net.runelite.client.plugins.Plugin;
import net.runelite.client.plugins.PluginDescriptor;
import net.runelite.client.ui.ClientToolbar;
import net.runelite.client.ui.NavigationButton;
import net.runelite.client.ui.overlay.worldmap.WorldMapPointManager;
import net.runelite.client.util.ImageUtil;
import net.runelite.client.util.LinkBrowser;
import net.runelite.http.api.item.ItemPrice;
import okhttp3.OkHttpClient;

@Slf4j
@PluginDescriptor(
	name = "Quest Shopper",
	description = "Pick quests, see what items you're missing, and where to get them, grouped by area with GE prices",
	tags = {"quest", "shopping", "items", "bank", "grand exchange", "wiki"}
)
public class QuestShopperPlugin extends Plugin
{
	static final String GROUP = "questshopper";
	private static final String WIKI = "https://oldschool.runescape.wiki/w/";

	@Inject
	private Client client;
	@Inject
	private ClientThread clientThread;
	@Inject
	private ClientToolbar clientToolbar;
	@Inject
	private ItemManager itemManager;
	@Inject
	private ConfigManager configManager;
	@Inject
	private OkHttpClient http;
	@Inject
	private Gson gson;
	@Inject
	private WorldMapPointManager worldMapPointManager;
	@Inject
	private EventBus eventBus;

	private WikiClient wiki;
	/** Walking distances, from the Shortest Path plugin when it's installed. */
	private Walking walking;

	private MapPins pins;

	private ShopperPanel panel;
	private NavigationButton navButton;

	private OwnedItems owned;
	/** Set when items changed; the list is replanned once on the next game tick, however many events came in. */
	private boolean itemsChanged;
	/** Owned counts of the items the current list cares about, as of the last replan. */
	private Map<String, Integer> lastOwnedOfInterest = new HashMap<>();
	private boolean bankChanged;
	/** Source keys the player said not to suggest, e.g. a locked house. Written from Swing, read on the client thread. */
	private Set<String> blocked = ConcurrentHashMap.newKeySet();
	/** Item name to the player's chosen source key, or Planner.GE. Written from Swing, read on the client thread. */
	private Map<String, String> choices = new ConcurrentHashMap<>();

	/** What the wiki says about the picked quests; null until "Build shopping list" has run. */
	private QuestLookup list;
	/** Quests on the current list, checked now and then so finished ones drop off. */
	private volatile List<Quest> listedQuests = new ArrayList<>();
	private int ticks;
	/** Item name to GE item id, looked up once per list. */
	private Map<String, Integer> itemIds;
	/** Where the route starts: the player's position when the list was built or the route refreshed. */
	private int startX;
	private int startY;

	@Override
	protected void startUp()
	{
		walking = new Walking(eventBus);
		owned = new OwnedItems(itemManager);
		pins = new MapPins(worldMapPointManager);
		wiki = new WikiClient(http, gson);
		choices = new ConcurrentHashMap<>(load(configManager.getConfiguration(GROUP, "choices"), new TypeToken<Map<String, String>>(){}));
		blocked.addAll(load(configManager.getConfiguration(GROUP, "blocked"), new TypeToken<Map<String, Boolean>>(){}).keySet());
		String saved = configManager.getConfiguration(GROUP, "quests");
		Set<String> picked = saved == null || saved.isEmpty() ? new LinkedHashSet<>() : new LinkedHashSet<>(Arrays.asList(saved.split("\n")));

		panel = new ShopperPanel(this, picked);
		navButton = NavigationButton.builder()
			.tooltip("Quest Shopper")
			.icon(ImageUtil.loadImageResource(getClass(), "icon.png"))
			.priority(7)
			.panel(panel)
			.build();
		clientToolbar.addNavigation(navButton);

		clientThread.invokeLater(() ->
		{
			if (client.getGameState() == GameState.LOGGED_IN)
			{
				onLogin();
			}
			else
			{
				showQuests(Arrays.stream(Quest.values()).map(Quest::getName).sorted().collect(Collectors.toList()), new ArrayList<>());
			}
		});
	}

	@Override
	protected void shutDown()
	{
		clientToolbar.removeNavigation(navButton);
		pins.clear();
		panel = null;
		list = null;
		owned.clear();
	}

	@Subscribe
	public void onGameStateChanged(GameStateChanged e)
	{
		if (e.getGameState() == GameState.LOGGED_IN)
		{
			clientThread.invokeLater(this::onLogin);
		}
	}

	@Subscribe
	public void onItemContainerChanged(ItemContainerChanged e)
	{
		if (owned.update(e.getContainerId(), e.getItemContainer()))
		{
			itemsChanged = true;
			bankChanged |= e.getContainerId() == InventoryID.BANK;
		}
	}

	@Subscribe
	public void onPluginMessage(PluginMessage message)
	{
		walking.onPluginMessage(message);
	}

	@Subscribe
	public void onGameTick(GameTick tick)
	{
		if (++ticks % 10 == 0 && listedQuests.stream().anyMatch(q -> q.getState(client) == QuestState.FINISHED))
		{
			dropFinishedQuests(); // checked every 6 seconds, only for the few quests on the list
		}
		if (walking.answered)
		{
			walking.answered = false;
			if (list != null)
			{
				replan(); // Shortest Path measured some of the route's walks
			}
		}
		if (bankChanged)
		{
			bankChanged = false;
			configManager.setRSProfileConfiguration(GROUP, "bankItems", gson.toJson(owned.bank()));
		}
		if (itemsChanged)
		{
			itemsChanged = false;
			if (list != null && !ownedOfInterest(owned.all()).equals(lastOwnedOfInterest))
			{
				replan(); // only when something on the list (or a material for it) changed
			}
		}
	}

	/** Client thread: load this account's remembered bank and list the quests not yet finished. */
	private void onLogin()
	{
		owned.setBank(load(configManager.getRSProfileConfiguration(GROUP, "bankItems"), new TypeToken<Map<Integer, Integer>>(){}));
		listQuests();
		replan();
	}

	/** Client thread: show quests split into not yet finished and finished. */
	private void listQuests()
	{
		Map<Boolean, List<String>> finished = Arrays.stream(Quest.values())
			.sorted((a, b) -> a.getName().compareTo(b.getName()))
			.collect(Collectors.partitioningBy(q -> q.getState(client) == QuestState.FINISHED,
				Collectors.mapping(Quest::getName, Collectors.toList())));
		showQuests(finished.get(false), finished.get(true));
	}

	/** Called from the panel when finished quests were unticked. */
	void savePicks(List<String> picked)
	{
		configManager.setConfiguration(GROUP, "quests", String.join("\n", picked));
	}

	/** Client thread: a quest on the list was finished, so untick it and build the list again. */
	private void dropFinishedQuests()
	{
		listedQuests = new ArrayList<>();
		listQuests(); // unticks it; the panel then rebuilds from what's still ticked
		SwingUtilities.invokeLater(() -> panel.rebuildWithoutFinished());
	}

	/** Called from the panel when nothing is left ticked: forget the list and its pins. */
	void forgetList()
	{
		clientThread.invoke(() ->
		{
			list = null;
			pins.clear();
		});
	}

	private void showQuests(List<String> todo, List<String> done)
	{
		SwingUtilities.invokeLater(() ->
		{
			if (panel != null)
			{
				panel.setQuests(todo, done);
			}
		});
	}

	/** Called from the panel. Reads the quests, then every item's sources, from the wiki. */
	void build(List<String> quests)
	{
		configManager.setConfiguration(GROUP, "quests", String.join("\n", quests));
		listedQuests = Arrays.stream(Quest.values()).filter(q -> quests.contains(q.getName())).collect(Collectors.toList());
		clientThread.invoke(this::markStart);
		new QuestLookup(wiki, this::status).run(quests)
			.thenAccept(lookup -> clientThread.invoke(() ->
			{
				list = lookup;
				itemIds = null;
				replan();
			}))
			.exceptionally(err ->
			{
				log.debug("Quest Shopper wiki lookup failed", err);
				status("Couldn't reach the OSRS Wiki. Check your connection and try again.");
				return null;
			});
	}

	/** Called from the panel: never suggest this place again (it's locked, too far, or the player just dislikes it). */
	void block(Planner.Source place)
	{
		blocked.add(place.key());
		Map<String, Boolean> saved = new HashMap<>();
		blocked.forEach(key -> saved.put(key, true));
		configManager.setConfiguration(GROUP, "blocked", gson.toJson(saved));
		clientThread.invoke(this::replan);
	}

	/** Called from the panel: forget every place the player ruled out. */
	void unblockAll()
	{
		blocked.clear();
		configManager.unsetConfiguration(GROUP, "blocked");
		clientThread.invoke(this::replan);
	}

	int blockedCount()
	{
		return blocked.size();
	}

	/**
	 * Client thread: whether the player meets every requirement ("skill:Cooking:32", "quest:X", "started:X").
	 * False if any is missed, null if any can't be checked, true otherwise.
	 */
	private Boolean meets(List<String> requires)
	{
		Boolean result = Boolean.TRUE;
		for (String requirement : requires)
		{
			String[] part = requirement.split(":", 3);
			Boolean ok = null;
			if (part[0].equals("skill") && part.length == 3)
			{
				Integer level = level(part[1]);
				ok = level == null ? null : level >= Integer.parseInt(part[2]);
			}
			else if (part[0].equals("quest") || part[0].equals("started"))
			{
				QuestState state = Arrays.stream(Quest.values()).filter(q -> q.getName().equalsIgnoreCase(part[1]))
					.findFirst().map(q -> q.getState(client)).orElse(null);
				ok = state == null ? null : part[0].equals("started") ? state != QuestState.NOT_STARTED : state == QuestState.FINISHED;
			}
			if (ok == Boolean.FALSE)
			{
				return false;
			}
			if (ok == null)
			{
				result = null;
			}
		}
		return result;
	}

	/** Called from the panel: hide the world map pins, or put them back. */
	void togglePins()
	{
		pins.toggle();
		clientThread.invoke(this::replan); // redraws the pins, and the panel's button
	}

	boolean pinsShown()
	{
		return pins.shown();
	}

	/** True when routes are straight lines because Shortest Path isn't answering. */
	boolean straightLines()
	{
		return walking.unanswered();
	}

	/** Called from the panel: centre the in-game world map on a place. */
	void showOnMap(Planner.Source place)
	{
		clientThread.invoke(() ->
		{
			if (client.getWorldMap() != null)
			{
				client.getWorldMap().setWorldMapPositionTarget(new WorldPoint(place.x, Planner.surfaceY(place.y), 0));
			}
		});
		status("Open the world map to see " + place.where + ".");
	}

	/** GE cost of one item made this way (gp fees included), or -1 if a material has no GE price. */
	private static long costToMake(WikiParser.Recipe recipe, Map<String, Long> prices)
	{
		long total = 0;
		for (Map.Entry<String, Integer> material : recipe.materials.entrySet())
		{
			long each = material.getKey().equals("Coins") ? 1 : prices.getOrDefault(material.getKey(), -1L);
			if (each < 0)
			{
				return -1;
			}
			total += each * material.getValue();
		}
		return (total + recipe.makes - 1) / recipe.makes;
	}

	/** Client thread: whether the player meets every skill level, e.g. {"Crafting": 8}. */
	private boolean hasLevels(Map<String, Integer> levels)
	{
		for (Map.Entry<String, Integer> level : levels.entrySet())
		{
			Integer real = level(level.getKey());
			if (real != null && real < level.getValue())
			{
				return false;
			}
		}
		return true;
	}

	/** Client thread: whether the player has the level to use this type, e.g. 41 Mining for a rune pickaxe. */
	private boolean canUse(String type)
	{
		Object[] requirement = WikiParser.levelToUse(type);
		if (requirement == null)
		{
			return true;
		}
		Integer real = level((String) requirement[0]);
		return real == null || real >= (Integer) requirement[1];
	}

	/** Called from the panel: remember where the player wants to get an item. Null resets to the default. */
	void choose(String item, String choice)
	{
		if (choice == null)
		{
			choices.remove(item);
		}
		else
		{
			choices.put(item, choice);
		}
		configManager.setConfiguration(GROUP, "choices", gson.toJson(choices));
		clientThread.invoke(this::replan);
	}

	/** Called from the panel: plan the route again from where the player is standing now. */
	void refreshRoute()
	{
		clientThread.invoke(() ->
		{
			markStart();
			replan();
		});
	}

	/** Client thread: remember the player's position as the route's start (underground counts as the land above). */
	private void markStart()
	{
		Player player = client.getLocalPlayer();
		if (player == null || player.getWorldLocation() == null)
		{
			startX = 0;
			startY = 0;
			return;
		}
		WorldPoint here = player.getWorldLocation();
		startX = here.getX();
		startY = here.getY(); // real position; straight lines and area names move dungeons up themselves
	}

	void openWiki(String page)
	{
		LinkBrowser.browse(WIKI + page.replace(WikiParser.ANY_TYPE, "").replace(' ', '_'));
	}

	/** Client thread: recount what the player has, price everything, and redraw the list. */
	private void replan()
	{
		if (list == null || panel == null)
		{
			return;
		}

		Map<String, Integer> have = owned.all();
		lastOwnedOfInterest = ownedOfInterest(have);
		Map<String, Long> prices = prices();
		Map<String, List<Planner.Source>> planSources = usableSources();

		Map<String, String> typeToGet = pickTypes(have, prices, planSources);
		Map<String, Integer> planNeed = new LinkedHashMap<>(list.need);
		Map<String, Set<String>> planQuests = new HashMap<>(list.questsFor);
		Map<String, String> cheaperToMake = new HashMap<>();
		Map<String, String> making = new LinkedHashMap<>();
		planMaking(have, prices, planNeed, planQuests, cheaperToMake, making);

		Planner.Plan plan = Planner.plan(planNeed, planQuests, have, planSources, prices, choices, startX, startY, walking);
		walking.ask(plan.legs);
		plan.typeToGet.putAll(typeToGet);
		plan.cheaperToMake.putAll(cheaperToMake);
		plan.making.putAll(making);
		pins.show(plan);

		List<String> gaps = skillGaps();
		boolean bankSeen = owned.bankSeen();
		String startArea = SourceParser.nearestArea(startX, startY);
		List<String> missingPages = list.notFound;
		Map<String, Set<String>> fromQuests = list.given;
		SwingUtilities.invokeLater(() ->
		{
			if (panel != null)
			{
				panel.show(plan, gaps, missingPages, fromQuests, bankSeen, startArea);
			}
		});
	}

	private boolean loggedIn()
	{
		return client.getGameState() == GameState.LOGGED_IN;
	}

	/** Client thread: GE price of every item the list might use. Item ids are looked up once per list. */
	private Map<String, Long> prices()
	{
		if (itemIds == null)
		{
			itemIds = new HashMap<>();
			List<String> names = new ArrayList<>(list.need.keySet());
			list.anyTypes.values().forEach(names::addAll);
			list.recipes.values().forEach(ways -> ways.forEach(r -> names.addAll(r.materials.keySet())));
			for (String item : names)
			{
				itemManager.search(item).stream()
					.filter(p -> p.getName().equalsIgnoreCase(item))
					.map(ItemPrice::getId)
					.findFirst()
					.ifPresent(id -> itemIds.put(item, id));
			}
		}
		Map<String, Long> prices = new HashMap<>();
		itemIds.forEach((item, id) -> prices.put(item, itemManager.getItemPrice(id)));
		return prices;
	}

	/**
	 * Client thread: every item's sources, without the places the player hid and the locked ones they
	 * can't get into. Locked places they can get into lose their warning; ones we can't check keep it.
	 */
	private Map<String, List<Planner.Source>> usableSources()
	{
		boolean canCheck = loggedIn();
		Map<String, List<Planner.Source>> usable = new HashMap<>();
		list.sources.forEach((item, found) -> usable.put(item, found.stream()
			.filter(source -> !blocked.contains(source.key()))
			.map(source -> !source.gated || !canCheck ? source
				: meets(source.requires) == Boolean.TRUE ? source.unlocked()
				: meets(source.requires) == Boolean.FALSE ? null : source)
			.filter(Objects::nonNull)
			.collect(Collectors.toList())));
		return usable;
	}

	/**
	 * Client thread: for "Nails (any type)" items, counts every type owned and picks the cheapest type the
	 * player can use (members types are skipped on free worlds). The item takes that type's sources and price.
	 */
	private Map<String, String> pickTypes(Map<String, Integer> have, Map<String, Long> prices,
		Map<String, List<Planner.Source>> planSources)
	{
		Map<String, String> typeToGet = new HashMap<>();
		boolean loggedIn = loggedIn();
		boolean freeWorld = loggedIn && !client.getWorldType().contains(WorldType.MEMBERS);
		list.anyTypes.forEach((item, types) ->
		{
			have.put(item.toLowerCase(), types.stream().mapToInt(t -> have.getOrDefault(t.toLowerCase(), 0)).sum());
			String cheapest = types.stream()
				.filter(t -> !loggedIn || canUse(t))
				.filter(t -> !freeWorld || !itemIds.containsKey(t) || !itemManager.getItemComposition(itemIds.get(t)).isMembers())
				.min(Comparator.comparingLong(t -> prices.getOrDefault(t, Long.MAX_VALUE)))
				.orElse(types.get(0));
			typeToGet.put(item, cheapest);
			planSources.put(item, planSources.getOrDefault(cheapest, new ArrayList<>()));
			if (prices.containsKey(cheapest))
			{
				prices.put(item, prices.get(cheapest));
			}
		});
		return typeToGet;
	}

	/**
	 * Client thread: for items with a recipe, notes when making is cheaper than buying. Items the player
	 * chose to make are swapped for their materials in {@code planNeed}.
	 */
	private void planMaking(Map<String, Integer> have, Map<String, Long> prices, Map<String, Integer> planNeed,
		Map<String, Set<String>> planQuests, Map<String, String> cheaperToMake, Map<String, String> making)
	{
		boolean loggedIn = loggedIn();
		list.recipes.forEach((item, ways) ->
		{
			int missing = list.need.getOrDefault(item, 0) - have.getOrDefault(item.toLowerCase(), 0);
			WikiParser.Recipe best = null;
			long bestCost = Long.MAX_VALUE;
			for (WikiParser.Recipe way : ways)
			{
				long cost = costToMake(way, prices);
				if (cost >= 0 && cost < bestCost && (!loggedIn || hasLevels(way.skills)))
				{
					best = way;
					bestCost = cost;
				}
			}
			if (missing <= 0 || best == null)
			{
				return;
			}

			String where = best.facility.isEmpty() ? "" : " at " + best.facility;
			if (Planner.MAKE.equals(choices.get(item)))
			{
				int batches = (missing + best.makes - 1) / best.makes;
				planNeed.remove(item);
				List<String> parts = new ArrayList<>();
				for (Map.Entry<String, Integer> material : best.materials.entrySet())
				{
					int amount = material.getValue() * batches;
					planNeed.merge(material.getKey(), amount, Integer::sum);
					planQuests.computeIfAbsent(material.getKey(), k -> new TreeSet<>()).add("making " + item);
					parts.add(material.getKey().equals("Coins") ? String.format("%,d gp", amount) : amount + " × " + material.getKey());
				}
				making.put(item, missing + " × " + item + ": " + String.join(", ", parts) + where
					+ (best.tools.isEmpty() ? "" : " · needs " + best.tools));
				return;
			}

			long buy = prices.getOrDefault(item, -1L);
			if (buy < 0)
			{
				cheaperToMake.put(item, String.format("Can be made: %,d gp each%s", bestCost, where));
			}
			else if (bestCost < buy)
			{
				cheaperToMake.put(item, String.format("Cheaper to make: %,d gp each%s, saves %,d gp each", bestCost, where, buy - bestCost));
			}
		});
	}

	/** Client thread: "Mining 1 / 10 (The Knight's Sword)" for each skill the quests need more of. */
	private List<String> skillGaps()
	{
		List<String> gaps = new ArrayList<>();
		if (!loggedIn())
		{
			return gaps;
		}
		list.skillNeed.forEach((name, needed) ->
		{
			Integer level = level(name);
			if (level != null && level < needed)
			{
				gaps.add(name + " " + level + " / " + needed + " (" + String.join(", ", list.skillQuests.get(name)) + ")");
			}
		});
		return gaps;
	}

	/** Client thread: the player's real level in a skill named like "Mining", or null for an unknown name. */
	private Integer level(String skillName)
	{
		return Arrays.stream(Skill.values()).filter(s -> s.getName().equalsIgnoreCase(skillName)).findFirst()
			.map(client::getRealSkillLevel).orElse(null);
	}

	/** The part of the owned counts that the current list uses: its items, their types, and recipe materials. */
	private Map<String, Integer> ownedOfInterest(Map<String, Integer> have)
	{
		Set<String> wanted = new HashSet<>();
		list.need.keySet().forEach(item -> wanted.add(item.toLowerCase()));
		list.anyTypes.values().forEach(types -> types.forEach(t -> wanted.add(t.toLowerCase())));
		list.recipes.values().forEach(ways -> ways.forEach(r -> r.materials.keySet().forEach(m -> wanted.add(m.toLowerCase()))));
		Map<String, Integer> out = new HashMap<>();
		wanted.forEach(name -> out.put(name, have.getOrDefault(name, 0)));
		return out;
	}

	private void status(String text)
	{
		SwingUtilities.invokeLater(() ->
		{
			if (panel != null)
			{
				panel.status(text);
			}
		});
	}

	private <T> T load(String json, TypeToken<T> type)
	{
		T value = null;
		try
		{
			value = json == null ? null : gson.fromJson(json, type.getType());
		}
		catch (RuntimeException e)
		{
			log.debug("Ignoring unreadable saved data", e);
		}
		if (value == null)
		{
			value = gson.fromJson("{}", type.getType());
		}
		return value;
	}
}
