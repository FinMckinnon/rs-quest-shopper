package com.questshopper;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Everything the wiki says about a set of quests: the items and levels they need, and every way of
 * getting each item. One instance per "Build shopping list"; {@link #run} fills it in.
 */
class QuestLookup
{
	private static final int MAX_DROPS = 5; // monsters per item whose pages are read for their locations

	/** Item name to the total needed across the quests. */
	final Map<String, Integer> need = new LinkedHashMap<>();
	/** Item name to the quests that need it. */
	final Map<String, Set<String>> questsFor = new HashMap<>();
	/** Skill name to the highest level any of the quests needs, and which quests need it. */
	final Map<String, Integer> skillNeed = new HashMap<>();
	final Map<String, Set<String>> skillQuests = new HashMap<>();
	/** Item name to every known way of getting it. */
	final Map<String, List<Planner.Source>> sources = new HashMap<>();
	/** Quests whose page has no item list. */
	final List<String> notFound = new ArrayList<>();
	/** Items the quests hand over themselves, to those quests. */
	final Map<String, Set<String>> given = new TreeMap<>();
	/** "Nails (any type)" style items to the types that count for them. */
	final Map<String, List<String>> anyTypes = new HashMap<>();
	/** Items that can be made, to their recipes. */
	final Map<String, List<WikiParser.Recipe>> recipes = new HashMap<>();

	private final WikiClient wiki;
	private final Consumer<String> status;
	private final Map<WikiParser.QuestItem, String> required = new LinkedHashMap<>(); // each requirement to its quest
	private final Map<String, Map<String, Integer>> perQuest = new LinkedHashMap<>();
	private final Set<String> reusable = new HashSet<>();
	private final Map<String, List<Planner.Source>> dropsFor = new HashMap<>();
	private final List<CompletableFuture<Void>> lookups = new ArrayList<>();

	QuestLookup(WikiClient wiki, Consumer<String> status)
	{
		this.wiki = wiki;
		this.status = status;
	}

	/**
	 * Reads the quest pages, then their items' pages, then shops and drops, then the pages that say
	 * where monsters, rocks, trees and shops are.
	 */
	CompletableFuture<QuestLookup> run(List<String> quests)
	{
		status.accept("Reading " + quests.size() + " quest" + (quests.size() == 1 ? "" : "s") + " from the wiki...");
		return wiki.pages(quests)
			.thenCompose(questPages ->
			{
				readQuests(quests, questPages);
				status.accept("Looking up where to get " + required.size() + " items...");
				return wiki.pages(itemTitles());
			})
			.thenCompose(itemPages ->
			{
				readItems(itemPages);
				return CompletableFuture.allOf(lookups.toArray(new CompletableFuture<?>[0]));
			})
			.thenCompose(done -> wiki.pages(placeTitles()))
			.thenCompose(placePages -> wiki.pages(guildTitles(placePages))
				.thenAccept(guildPages -> placeSources(placePages, guildPages)))
			.thenApply(done -> this);
	}

	private void readQuests(List<String> quests, Map<String, String[]> questPages)
	{
		for (String quest : quests)
		{
			String[] page = questPages.get(quest);
			List<Map<String, String>> details = page == null ? new ArrayList<>() : WikiParser.templates(page[1], "Quest details");
			if (details.isEmpty())
			{
				notFound.add(quest);
				continue;
			}
			Map<String, String> d = details.get(0);
			WikiParser.questItems(d.getOrDefault("items", "")).forEach(item -> required.put(item, quest));
			WikiParser.questSkills(d.getOrDefault("requirements", "")).forEach((skill, level) ->
			{
				skillNeed.merge(skill, level, Math::max);
				skillQuests.computeIfAbsent(skill, k -> new TreeSet<>()).add(quest);
			});
		}
	}

	/** Every linked option, plus its singular in case a quest links a plural with no page ("bolts of cloth"). */
	private List<String> itemTitles()
	{
		return required.keySet().stream().flatMap(item -> item.options.stream())
			.filter(name -> !name.equals("Coins"))
			.flatMap(name -> Stream.of(name, WikiParser.singular(name)))
			.distinct().collect(Collectors.toList());
	}

	/** Works out what each requirement really is, and starts looking up where to get it. */
	private void readItems(Map<String, String[]> itemPages)
	{
		required.forEach((requirement, quest) ->
		{
			// A general page like "Nails" or "Pickaxe" that lists several types: any of them will do
			String[] general = itemPages.get(requirement.options.get(0));
			List<String> types = general == null || isItemPage(general[1]) ? new ArrayList<>()
				: WikiParser.variants(general[0], general[1]);
			if (!types.isEmpty())
			{
				String item = general[0] + WikiParser.ANY_TYPE;
				if (add(item, requirement.qty(), quest, requirement.givenInQuest, WikiParser.reusable(general[0], "")))
				{
					anyTypes.put(item, types);
					types.forEach(type -> lookUpSources(type, null));
				}
				return;
			}

			// The first option that's an item; the others are places, NPCs, skills or general pages
			for (int i = 0; i < requirement.options.size(); i++)
			{
				String option = requirement.options.get(i);
				String[] page = itemPages.getOrDefault(option, itemPages.get(WikiParser.singular(option)));
				if (option.equals("Coins"))
				{
					add("Coins", requirement.quantities.get(i), quest, requirement.givenInQuest, false);
					return;
				}
				if (page != null && isItemPage(page[1]))
				{
					String item = page[0];
					if (add(item, requirement.quantities.get(i), quest, requirement.givenInQuest, WikiParser.reusable(item, page[1])))
					{
						lookUpSources(item, page[1]);
						lookUpRecipes(item, page[1]);
					}
					return;
				}
			}

			// A link to a page that doesn't exist: list it under "No known source" rather than lose it
			boolean noPage = requirement.options.stream()
				.noneMatch(o -> itemPages.containsKey(o) || itemPages.containsKey(WikiParser.singular(o)));
			if (noPage && !requirement.givenInQuest)
			{
				add(requirement.options.get(0), requirement.qty(), quest, requirement.givenInQuest, false);
			}
		});

		// Tools and gear are kept after a quest, so quests share one; anything else is used up and adds up
		perQuest.forEach((item, byQuest) -> need.put(item, reusable.contains(item)
			? byQuest.values().stream().mapToInt(Integer::intValue).max().orElse(0)
			: byQuest.values().stream().mapToInt(Integer::intValue).sum()));
	}

	/** Counts an item towards a quest, or notes that the quest hands it over. True if it needs collecting. */
	private boolean add(String item, int amount, String quest, boolean givenInQuest, boolean keptAfterUse)
	{
		if (givenInQuest)
		{
			given.computeIfAbsent(item, k -> new TreeSet<>()).add(quest);
			return false;
		}
		perQuest.computeIfAbsent(item, k -> new LinkedHashMap<>()).merge(quest, amount, Integer::sum);
		questsFor.computeIfAbsent(item, k -> new TreeSet<>()).add(quest);
		if (keptAfterUse)
		{
			reusable.add(item);
		}
		return true;
	}

	private void lookUpRecipes(String item, String page)
	{
		List<WikiParser.Recipe> ways = WikiParser.recipes(item, page);
		if (!ways.isEmpty())
		{
			recipes.put(item, ways);
			ways.forEach(r -> r.materials.keySet().stream().filter(m -> !m.equals("Coins")).forEach(m -> lookUpSources(m, null)));
		}
	}

	/** Starts the shop and drop lookups for an item, and reads spawns from its page if given. Each item once. */
	private void lookUpSources(String item, String page)
	{
		List<Planner.Source> found = new ArrayList<>(page == null ? new ArrayList<>() : SourceParser.spawns(page));
		synchronized (sources)
		{
			if (sources.putIfAbsent(item, found) != null)
			{
				return;
			}
		}
		lookups.add(wiki.shopsSelling(item).thenAcceptBoth(wiki.monstersDropping(item), (shops, drops) ->
		{
			List<Planner.Source> drop = SourceParser.drops(drops);
			synchronized (sources)
			{
				found.addAll(SourceParser.shops(shops));
				dropsFor.put(item, drop.subList(0, Math.min(MAX_DROPS, drop.size())));
			}
		}));
	}

	/** Pages that say where things are: dropping monsters, the rocks or trees ores and logs come from, and shops. */
	private List<String> placeTitles()
	{
		return Stream.of(
				dropsFor.values().stream().flatMap(List::stream).map(d -> d.where),
				sources.keySet().stream().map(SourceParser::gatheringPage).filter(Objects::nonNull),
				sources.values().stream().flatMap(List::stream).filter(s -> "Shop".equals(s.type)).map(s -> s.where))
			.flatMap(titles -> titles).distinct().collect(Collectors.toList());
	}

	/** The guilds that shops are in, whose pages say what gets you in. */
	private static List<String> guildTitles(Map<String, String[]> placePages)
	{
		return placePages.values().stream().map(page -> SourceParser.guildOf(page[1]))
			.filter(Objects::nonNull).distinct().collect(Collectors.toList());
	}

	/** Puts shops, drops and mining or woodcutting spots on the map. */
	private void placeSources(Map<String, String[]> placePages, Map<String, String[]> guildPages)
	{
		sources.replaceAll((item, list) -> SourceParser.placeShops(list, placePages, guildPages));

		Map<String, List<SourceParser.Place>> places = new HashMap<>();
		placePages.forEach((title, page) -> places.put(title, SourceParser.places(page[1])));
		Set<String> scenery = placePages.entrySet().stream().filter(e -> SourceParser.isScenery(e.getValue()[1]))
			.map(Map.Entry::getKey).collect(Collectors.toSet());
		dropsFor.forEach((item, drops) -> sources.get(item).addAll(SourceParser.placeDrops(drops, places, scenery)));

		sources.forEach((item, list) ->
		{
			String rocksOrTrees = SourceParser.gatheringPage(item);
			String[] page = rocksOrTrees == null ? null : placePages.get(rocksOrTrees);
			if (page != null)
			{
				list.addAll(SourceParser.gathering(item, page[1]));
			}
		});
	}

	private static boolean isItemPage(String wikitext)
	{
		return wikitext.matches("(?is).*\\{\\{\\s*Infobox[ _]Item.*");
	}
}
