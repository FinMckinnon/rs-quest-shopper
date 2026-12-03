package com.questshopper;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class PlannerTest
{
	@Test
	public void parsesQuestDetails()
	{
		String page = "{{Quest details\n|start = Talk to [[Hassan]]\n"
			+ "|requirements = * {{SCP|Mining|10|link=yes}}\n* {{SCP|Crafting|5}}\n"
			+ "|items = * 3 [[Beer]]s\n* [[Bucket of milk]] or [[bottomless milk bucket]]\n"
			+ "** Milk a [[cow]] to get one\n* {{plink|Pink skirt}}\n* {{Coins|100}}\n* [[File:Rope.png]] [[rope]]\n"
			+ "|recommended = * [[Varrock teleport]]\n}}";

		Map<String, String> p = WikiParser.templates(page, "Quest details").get(0);
		Map<String, Integer> items = firstOptions(WikiParser.questItems(p.get("items")));
		assertEquals(Integer.valueOf(3), items.get("Beer"));
		assertEquals(Integer.valueOf(1), items.get("Bucket of milk"));
		assertTrue(!items.containsKey("Bottomless milk bucket") && !items.containsKey("Cow"));
		assertEquals(Integer.valueOf(1), items.get("Pink skirt"));
		assertEquals(Integer.valueOf(100), items.get("Coins"));
		assertEquals(Integer.valueOf(1), items.get("Rope"));
		assertTrue(!items.containsKey("Varrock teleport"));
		assertEquals(Integer.valueOf(10), WikiParser.questSkills(p.get("requirements")).get("Mining"));

		// Daddy's Home: number mid-sentence, a general first link with an example, and links inside brackets
		List<WikiParser.QuestItem> nails = WikiParser.questItems("* At least 16 [[nails]] of any type, e.g. [[steel nails]] "
			+ "(more are recommended as nails bend when building furniture. 100 is recommended at 1 [[Construction]], "
			+ "obtainable from the [[Sawmill]] during the quest)\n* 2 [[iron bar]]s and a [[hammer]]");
		assertEquals(3, nails.size());
		assertTrue(!nails.get(0).givenInQuest); // the note's "obtainable ... during the quest" is about extra nails
		assertEquals(Arrays.asList("Nails", "Steel nails"), nails.get(0).options);
		assertEquals(16, nails.get(0).qty());
		assertEquals(2, nails.get(1).qty());
		assertEquals("Hammer", nails.get(2).options.get(0));

		// Seen on other quests: items the quest hands over, brackets inside names, and alternatives with their own amount
		assertTrue(WikiParser.questItems("* [[Hammer]] (obtained from Yarlo during the quest)").get(0).givenInQuest);
		List<WikiParser.QuestItem> other = WikiParser.questItems("* [[Bat bones]] (obtainable during the quest)\n"
			+ "* [[Harralander potion (unf)]] (or a [[harralander]] and a [[vial of water]])\n"
			+ "* A [[magic]] or [[ranged]] weapon, or 10,000 [[coins]]");
		assertTrue(other.get(0).givenInQuest);
		assertEquals("Harralander potion (unf)", other.get(1).options.get(0));
		assertTrue(!other.get(1).givenInQuest);
		assertEquals(Arrays.asList("Magic", "Ranged", "Coins"), other.get(2).options);
		assertEquals(Integer.valueOf(10000), other.get(2).quantities.get(2));
		assertEquals(1, nails.get(2).qty());
	}

	@Test
	public void parsesSourcesAndPages()
	{
		List<Planner.Source> spawns = SourceParser.spawns(
			"{{ItemSpawnLine|name=Bucket|location=[[Lumbridge]] cow pen|members=No|x:3176,y:3317|x:3180,y:3320}}");
		assertEquals("Lumbridge", spawns.get(0).area);
		assertEquals("2 spots", spawns.get(0).detail);

		JsonObject shop = json("{\"bucket\":[{\"sold_by\":\"Lumbridge General Store\",\"store_sell_price\":\"2\","
			+ "\"sold_item_json\":\"{\\\"Location\\\":\\\"[[Lumbridge]]\\\"}\"}]}");
		assertEquals("Lumbridge", SourceParser.shops(shop).get(0).area);
		assertEquals("2 gp", SourceParser.shops(shop).get(0).detail);

		JsonObject drop = json("{\"bucket\":[{\"page_name\":\"Imp\",\"drop_json\":\"{\\\"Rarity\\\":\\\"5/128\\\"}\"}]}");
		assertEquals(5 / 128.0, SourceParser.drops(drop).get(0).odds, 1e-9);
		assertEquals(1 / 5000.0, SourceParser.odds("1/5,000"), 1e-12);

		JsonObject q = json("{\"query\":{\"normalized\":[{\"from\":\"beer\",\"to\":\"Beer\"}],"
			+ "\"redirects\":[{\"from\":\"Iron bars\",\"to\":\"Iron bar\"}],"
			+ "\"pages\":[{\"title\":\"Beer\",\"revisions\":[{\"slots\":{\"main\":{\"content\":\"B\"}}}]},"
			+ "{\"title\":\"Iron bar\",\"revisions\":[{\"slots\":{\"main\":{\"content\":\"I\"}}}]}]}}");
		Map<String, String[]> pages = WikiParser.pages(q, Arrays.asList("beer", "Iron bars", "Nope"));
		assertEquals("Beer", pages.get("beer")[0]);
		assertEquals("Iron bar", pages.get("Iron bars")[0]);
		assertTrue(!pages.containsKey("Nope"));
	}

	@Test
	public void groupsByBusiestAreaAndHonoursChoices()
	{
		Map<String, Integer> need = new HashMap<>();
		need.put("Bucket", 2);
		need.put("Onion", 1);
		need.put("Black bead", 1);
		need.put("Rat's tail", 1);
		need.put("Hammer", 1);
		need.put("Coins", 100);

		Map<String, List<Planner.Source>> src = new HashMap<>();
		Planner.Source varrockShop = shop("Varrock General Store", "Varrock");
		src.put("Bucket", Arrays.asList(varrockShop, shop("Lumbridge General Store", "Lumbridge"),
			new Planner.Source("Spawn", "Falador farm", "Falador", "1 spot", 1, 3050, 3300)));
		src.put("Onion", Arrays.asList(new Planner.Source("Spawn", "Fred's farm", "Lumbridge", "4 spots", 1, 3190, 3270)));
		src.put("Black bead", Arrays.asList(drop("Imp", 5 / 128.0)));
		src.put("Rat's tail", Arrays.asList(drop("Rat", 1)));

		Map<String, Long> prices = new HashMap<>();
		prices.put("Bucket", 3L);
		prices.put("Black bead", 1000L);

		Map<String, Integer> have = new HashMap<>();
		have.put("hammer", 1);

		Planner.Plan plan = Planner.plan(need, new HashMap<>(), have, src, prices, new HashMap<>(), 0, 0);
		assertEquals("Lumbridge", plan.areas.get(0).title);  // bucket joins the onion in Lumbridge
		assertEquals(2, plan.areas.get(0).lines.size());
		assertEquals("Black bead", plan.ge.lines.get(0).item);  // 5/128 drop, tradeable: buy it
		assertEquals(1000L, plan.geTotal);
		assertEquals("Kill: Rat", plan.areas.get(1).title);   // untradeable, so farm it
		assertEquals("Hammer", plan.done.get(0).item);
		assertEquals(100, plan.coins.need);

		Map<String, String> choices = new HashMap<>();
		choices.put("Bucket", varrockShop.key());
		choices.put("Onion", Planner.GE); // untradeable, so the GE choice is ignored
		plan = Planner.plan(need, new HashMap<>(), have, src, prices, choices, 0, 0);
		assertTrue(plan.areas.stream().anyMatch(s -> s.title.equals("Varrock")));
		assertTrue(plan.ge.lines.stream().noneMatch(l -> l.item.equals("Onion")));
		assertNull(plan.nowhere.lines.isEmpty() ? null : plan.nowhere.lines.get(0));
	}

	@Test
	public void placesDropsAndKillsNearOtherItems()
	{
		Map<String, List<SourceParser.Place>> where = new HashMap<>();
		where.put("Rat", SourceParser.places("{{LocLine|name=Rat|location=[[Varrock]] sewers|levels=1|x:3237,y:9867}}"
			+ "{{LocLine|name=Rat|location=[[Lumbridge]] castle cellar|levels=1}}"));
		assertEquals(9867, where.get("Rat").get(0).y); // real position, so Shortest Path can walk there
		assertEquals(3467, Planner.surfaceY(9867)); // the land above, for straight lines and map pins
		List<Planner.Source> placed = SourceParser.placeDrops(Arrays.asList(drop("Rat", 1), drop("Imp", 0.04)), where, new HashSet<>());
		assertEquals(3, placed.size());
		assertEquals("Varrock", placed.get(0).area);
		assertEquals("Rat at Lumbridge castle cellar", placed.get(1).where);
		assertEquals("Kill: Imp", placed.get(2).area); // no known location: keeps its own group

		Map<String, Integer> need = new HashMap<>();
		need.put("Rat's tail", 1);
		need.put("Onion", 1);
		Map<String, List<Planner.Source>> src = new HashMap<>();
		src.put("Rat's tail", placed.subList(0, 2));
		src.put("Onion", Arrays.asList(new Planner.Source("Spawn", "Fred's farm", "Lumbridge", "4 spots", 1)));
		Planner.Plan plan = Planner.plan(need, new HashMap<>(), new HashMap<>(), src, new HashMap<>(), new HashMap<>(), 0, 0);
		assertEquals(1, plan.areas.size()); // the rat is killed in Lumbridge, beside the onion
		assertEquals("Lumbridge", plan.areas.get(0).title);
	}

	@Test
	public void walksAroundWallsOnceShortestPathAnswers()
	{
		Map<String, Integer> need = new HashMap<>();
		need.put("Lobster pot", 1);
		Map<String, List<Planner.Source>> src = new HashMap<>();
		src.put("Lobster pot", Arrays.asList(
			new Planner.Source("Shop", "Across the river", "Catherby", "20 gp", 1, 3100, 3380),
			new Planner.Source("Shop", "Round the corner", "Port Sarim", "20 gp", 1, 3000, 3250)));
		Walking walking = new Walking(new net.runelite.client.eventbus.EventBus());

		// Straight line: the shop across the river looks closest, so that walk gets measured
		Planner.Plan plan = Planner.plan(need, new HashMap<>(), new HashMap<>(), src, new HashMap<>(), new HashMap<>(), 3000, 3380, walking);
		assertEquals("Catherby", plan.areas.get(0).title);
		int[] leg = plan.legs.get(0);
		assertEquals(3100, leg[2]);

		// Shortest Path says it's a long way round; an unrelated answer is ignored
		Map<String, Object> answer = new HashMap<>();
		answer.put("id", Walking.key(leg[0], leg[1], leg[2], leg[3]));
		answer.put("reached", true);
		answer.put("cost", 350);
		walking.ask(plan.legs);
		walking.onPluginMessage(new net.runelite.client.events.PluginMessage("shortestpath", "result", answer));
		walking.onPluginMessage(new net.runelite.client.events.PluginMessage("shortestpath", "result", Map.of("id", "someone else's")));
		assertTrue(walking.answered);

		plan = Planner.plan(need, new HashMap<>(), new HashMap<>(), src, new HashMap<>(), new HashMap<>(), 3000, 3380, walking);
		assertEquals("Port Sarim", plan.areas.get(0).title);
		assertEquals(350, walking.between(3100, 3380, 3000, 3380), 0); // same both ways round
	}

	@Test
	public void readsWhatUnlocksAShop()
	{
		String guild = "{{Infobox Location\n|name = Cooks' Guild\n|requirement = {{SCP|Cooking|32}}\n}}\n"
			+ "The '''Cooks' Guild''' is a [[guild]]. To enter, players need 32 [[Cooking]] and must wear one of the following:\n"
			+ "*A [[chef's hat]] or [[golden chef's hat]]\n";
		assertEquals(Arrays.asList("skill:Cooking:32"), SourceParser.entryRequirements(guild));
		assertEquals("chef's hat", SourceParser.wearToEnter(guild));
		assertEquals(Arrays.asList("quest:Legends' Quest"), SourceParser.entryRequirements("|requirement = {{SCP|Quest}} [[Legends' Quest]]"));
		assertEquals(Arrays.asList("unknown"), SourceParser.entryRequirements("|requirement = 32 [[Quest points]]"));

		String romily = "{{Infobox Shop\n|location = [[Cooks' Guild]]\n|map = {{Map|x=3143|y=3450}}\n}}\n"
			+ "'''Romily Weaklax''' runs a pie shop.\n";
		String chest = "{{Infobox Shop\n|location = [[Lumbridge Castle]]\n}}\n"
			+ "The '''Culinaromancer's Chest''' is accessible to players during and after the [[Recipe for Disaster]] [[quest]]. It sells food.\n";
		Map<String, String[]> shops = new HashMap<>();
		shops.put("Romily Weaklax", new String[]{"Romily Weaklax", romily});
		shops.put("Culinaromancer's Chest", new String[]{"Culinaromancer's Chest", chest});
		Map<String, String[]> guilds = new HashMap<>();
		guilds.put("Cooks' Guild", new String[]{"Cooks' Guild", guild});
		List<Planner.Source> placed = SourceParser.placeShops(Arrays.asList(
			new Planner.Source("Shop", "Romily Weaklax", "Varrock", "100 gp", 1),
			new Planner.Source("Shop", "Culinaromancer's Chest", "Lumbridge", "7 gp", 1)), shops, guilds);
		assertTrue(placed.get(0).gated);
		assertEquals(Arrays.asList("skill:Cooking:32"), placed.get(0).requires);
		assertEquals("Cooks' Guild: 32 Cooking, wear a chef's hat", placed.get(0).entry);
		assertEquals(3143, placed.get(0).x);
		assertEquals(Arrays.asList("started:Recipe for Disaster"), placed.get(1).requires);
		assertTrue(!placed.get(0).unlocked().mayBeLocked());

		// A shop dearer than the GE isn't picked for a tradeable item, however close
		Map<String, Integer> need = new HashMap<>();
		need.put("Redberry pie", 1);
		Map<String, List<Planner.Source>> src = new HashMap<>();
		src.put("Redberry pie", Arrays.asList(new Planner.Source("Shop", "Pie stall", "Varrock", "400 gp", 1, 3212, 3424)));
		Map<String, Long> prices = new HashMap<>();
		prices.put("Redberry pie", 295L);
		Planner.Plan plan = Planner.plan(need, new HashMap<>(), new HashMap<>(), src, prices, new HashMap<>(), 3212, 3424);
		assertEquals(1, plan.ge.lines.size());
		prices.put("Redberry pie", 500L);
		plan = Planner.plan(need, new HashMap<>(), new HashMap<>(), src, prices, new HashMap<>(), 3212, 3424);
		assertEquals("Varrock", plan.areas.get(0).title);
	}

	@Test
	public void plansRouteFromWhereThePlayerIs()
	{
		// Standing in Varrock: clay from the nearby mine, not a shop across the world; far-only tradeables are bought
		Map<String, Integer> need = new HashMap<>();
		need.put("Clay", 6);
		need.put("Pink skirt", 1);
		need.put("Spice", 1);
		Map<String, List<Planner.Source>> src = new HashMap<>();
		src.put("Clay", SourceParser.gathering("Clay", "{{ObjectLocLine|name=Clay rocks|location=[[Varrock]] south-west mine|x:3180,y:3371|x:3183,y:3377}}"
			+ "{{ObjectLocLine|name=Clay rocks|location=[[Rimmington]] mine|x:2986,y:3240}}"));
		src.get("Clay").add(new Planner.Source("Shop", "Civitas clay seller", "Civitas illa Fortis", "5 gp", 1, 1680, 3130));
		src.put("Pink skirt", Arrays.asList(new Planner.Source("Shop", "Thessalia's", "Varrock", "2 gp", 1, 3204, 3415)));
		src.put("Spice", Arrays.asList(new Planner.Source("Shop", "Far bazaar", "Sophanem", "50 gp", 1, 3300, 2780)));
		Map<String, Long> prices = new HashMap<>();
		prices.put("Spice", 300L);
		prices.put("Clay", 100L);

		Planner.Plan plan = Planner.plan(need, new HashMap<>(), new HashMap<>(), src, prices, new HashMap<>(), 3212, 3424);
		assertEquals("Mine", src.get("Clay").get(0).type);
		assertEquals("2 rocks", src.get("Clay").get(0).detail);
		assertEquals(1, plan.areas.size());
		assertEquals("Varrock", plan.areas.get(0).title);
		assertEquals(2, plan.areas.get(0).lines.size());
		assertEquals("Spice", plan.ge.lines.get(0).item);
		assertEquals("Iron rocks", SourceParser.gatheringPage("Iron ore"));
		assertEquals("3,250 gp", ShopperPanel.cost(new Planner.Source("Shop", "Sawmill", "Varrock", "650 gp", 1), 5));
		assertEquals("Free", ShopperPanel.cost(new Planner.Source("Spawn", "Farm", "Lumbridge", "2 spots", 1), 5));
		assertEquals(Arrays.asList("Bronze nails", "Steel nails"), WikiParser.variants("Nails",
			"Nails are used in [[Construction]]. Types: [[bronze nails]], [[steel nails]], [[Hammer]], [[Nails]]"));
		assertEquals(Arrays.asList("Rune pickaxe"), WikiParser.variants("Pickaxe", "[[Rune pickaxe]] [[Mining]]"));
		// Real quest bullets: optional extras, context links and bold "or"
		Map<String, Integer> knight = firstOptions(WikiParser.questItems("* 2 or 4 [[iron bar]]s (4 if you want your own [[blurite sword]])\n"
			+ "*30-40 [[coins]] for the Al Kharid [[toll gate]] if not using teleports"));
		assertEquals(Integer.valueOf(2), knight.get("Iron bar"));
		assertEquals(Integer.valueOf(40), knight.get("Coins"));
		assertTrue(!knight.containsKey("Toll gate"));
		assertTrue(WikiParser.variants("Magic", "{{Infobox Skill|name=Magic}} [[Ancient magic]] [[Lunar magic]]").isEmpty());
		// Types linked with plink, and types only named inside a table template
		assertEquals(Arrays.asList("Steel nails", "Bronze nails", "Iron nails", "Adamantite nails"), WikiParser.variants("Nails",
			"[[Steel nails]] are the only free-to-play type.\n{| \n| {{plink|Bronze nails}} || 3\n|}\n{{Nail row|iron nails|8}}{{Nail row|adamantite nails|116}}"));
		assertEquals(41, WikiParser.levelToUse("Rune pickaxe")[1]);
		assertEquals(5, WikiParser.levelToUse("Steel arrow")[1]);
		assertNull(WikiParser.levelToUse("Steel nails"));

		List<WikiParser.Recipe> plank = WikiParser.recipes("Plank", "{{Recipe|facilities=[[Sawmill]]|mat1=Logs|mat1quantity=1"
			+ "|mat2=Coins|mat2quantity=100|output1=Plank|output1quantity=1}}{{Recipe|mat1=Oak logs|output1=Oak plank}}");
		assertEquals(1, plank.size());
		assertEquals(Integer.valueOf(100), plank.get(0).materials.get("Coins"));
		assertEquals("Sawmill", plank.get(0).facility);
		List<WikiParser.Recipe> bowl = WikiParser.recipes("Unfired bowl", "{{Recipe|skill1=Crafting|skill1lvl=8|facilities=Potter's wheel"
			+ "|mat1=Soft clay|output1=Unfired bowl}}");
		assertEquals(Integer.valueOf(8), bowl.get(0).skills.get("Crafting"));

		// Spawn coordinates are plain unnamed values; the far members outpost and the Wilderness both lose to buying
		List<Planner.Source> planks = SourceParser.spawns("{{ItemSpawnLine|name=Plank|location=Barbarian Outpost - north of the agility course|members=Yes|2537,3572}}"
			+ "{{ItemSpawnLine|name=Plank|location=Wilderness - Graveyard of Shadows|members=No|3164,3676|3166,3678}}");
		assertEquals("Barbarian Outpost", planks.get(0).area);
		assertEquals(2537, planks.get(0).x);
		assertEquals("2 spots", planks.get(1).detail);
		Map<String, Integer> plankNeed = new HashMap<>();
		plankNeed.put("Plank", 10);
		Map<String, List<Planner.Source>> plankSources = new HashMap<>();
		plankSources.put("Plank", planks);
		Map<String, Long> plankPrice = new HashMap<>();
		plankPrice.put("Plank", 300L);
		Planner.Plan plankPlan = Planner.plan(plankNeed, new HashMap<>(), new HashMap<>(), plankSources, plankPrice,
			new HashMap<>(), 3212, 3424);
		assertEquals("Plank", plankPlan.ge.lines.get(0).item);
		assertTrue(new Planner.Source("Spawn", "House west of the Grand Exchange (locked door, requires key)", "Varrock", "", 1).mayBeLocked());
		assertTrue(!new Planner.Source("Spawn", "Lumbridge Castle kitchen", "Lumbridge", "", 1).mayBeLocked());
		assertTrue(WikiParser.reusable("Hammer", "{{Infobox Item|name=Hammer}}"));
		assertTrue(WikiParser.reusable("Bronze pickaxe", ""));
		assertTrue(WikiParser.reusable("Leather gloves", "{{Infobox Item}}\n{{Infobox Bonuses|astab=0}}"));
		assertTrue(!WikiParser.reusable("Rope", "{{Infobox Item|name=Rope}}"));
		assertEquals("Varrock", SourceParser.nearestArea(3215, 3430));
		assertEquals("Oak tree", SourceParser.gatheringPage("Oak logs"));
	}

	private static Map<String, Integer> firstOptions(List<WikiParser.QuestItem> items)
	{
		Map<String, Integer> out = new HashMap<>();
		items.forEach(i -> out.merge(i.options.get(0), i.qty(), Integer::sum));
		return out;
	}

	private static Planner.Source shop(String name, String area)
	{
		int[] centre = SourceParser.centre(area);
		return new Planner.Source("Shop", name, area, "2 gp", 1, centre[0], centre[1]);
	}

	private static Planner.Source drop(String monster, double odds)
	{
		return new Planner.Source("Drop", monster, "Kill: " + monster, "", odds);
	}

	private static JsonObject json(String s)
	{
		return new JsonParser().parse(s).getAsJsonObject();
	}
}
