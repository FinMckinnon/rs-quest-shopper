package com.questshopper;

import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.questshopper.WikiParser.*;

/**
 * Where items come from, read from the wiki: shops, monster drops, ground spawns, rocks and trees,
 * where each of those is on the map, and what it takes to get into a locked shop.
 */
final class SourceParser
{
	/** Places items are grouped under. A location containing one of these (longest first) belongs to it. */
	static final String[][] AREAS = {
		{"Draynor", "Draynor Village"}, {"Lumbridge", "Lumbridge"}, {"Port Sarim", "Port Sarim"},
		{"Rimmington", "Rimmington"}, {"Crafting Guild", "Rimmington"}, {"Falador", "Falador"},
		{"Dwarven Mine", "Falador"}, {"Grand Exchange", "Varrock"}, {"Varrock", "Varrock"},
		{"Champions' Guild", "Varrock"}, {"Edgeville", "Edgeville"}, {"Barbarian Village", "Barbarian Village"},
		{"Al Kharid", "Al Kharid"}, {"Barbarian Outpost", "Barbarian Outpost"}, {"Port Khazard", "Port Khazard"},
		{"Crandor", "Crandor"}, {"Ape Atoll", "Ape Atoll"}, {"Kebos", "Kebos Lowlands"}, {"Wizards' Tower", "Wizards' Tower"}, {"Musa Point", "Karamja"},
		{"Brimhaven", "Karamja"}, {"Karamja", "Karamja"}, {"Shilo", "Karamja"}, {"Taverley", "Taverley"},
		{"Burthorpe", "Burthorpe"}, {"Catherby", "Catherby"}, {"Camelot", "Seers' Village"},
		{"Seers'", "Seers' Village"}, {"Ardougne", "Ardougne"}, {"Yanille", "Yanille"},
		{"Tree Gnome Stronghold", "Gnome Stronghold"}, {"Gnome Stronghold", "Gnome Stronghold"},
		{"Tree Gnome Village", "Tree Gnome Village"}, {"Canifis", "Canifis"}, {"Port Phasmatys", "Port Phasmatys"},
		{"Rellekka", "Rellekka"}, {"Ice Mountain", "Ice Mountain"}, {"Goblin Village", "Goblin Village"},
		{"Entrana", "Entrana"}, {"Wilderness", "Wilderness"}, {"Zanaris", "Zanaris"},
		{"Prifddinas", "Prifddinas"}, {"Hosidius", "Hosidius"}, {"Piscarilius", "Port Piscarilius"},
		{"Arceuus", "Arceuus"}, {"Lovakengj", "Lovakengj"}, {"Shayzien", "Shayzien"},
		{"Civitas", "Civitas illa Fortis"}, {"Fossil Island", "Fossil Island"}, {"Mos Le'Harmless", "Mos Le'Harmless"},
		{"Nardah", "Nardah"}, {"Pollnivneach", "Pollnivneach"}, {"Sophanem", "Sophanem"},
	};

	/** Rough centre of each area in world tiles, for measuring how far apart places are. */
	static final Map<String, int[]> CENTRES = new HashMap<>();

	static
	{
		Object[][] centres = {
			{"Draynor Village", 3093, 3244}, {"Lumbridge", 3222, 3218}, {"Port Sarim", 3023, 3208},
			{"Rimmington", 2957, 3214}, {"Falador", 2965, 3380}, {"Varrock", 3212, 3424},
			{"Edgeville", 3093, 3493}, {"Barbarian Village", 3082, 3420}, {"Al Kharid", 3293, 3174},
			{"Wizards' Tower", 3109, 3162}, {"Karamja", 2918, 3176}, {"Taverley", 2895, 3443},
			{"Burthorpe", 2899, 3544}, {"Catherby", 2813, 3447}, {"Seers' Village", 2726, 3485},
			{"Ardougne", 2662, 3305}, {"Yanille", 2605, 3093}, {"Gnome Stronghold", 2461, 3444},
			{"Tree Gnome Village", 2525, 3167}, {"Canifis", 3494, 3483}, {"Port Phasmatys", 3687, 3502},
			{"Rellekka", 2660, 3657}, {"Ice Mountain", 3007, 3478}, {"Goblin Village", 2956, 3505},
			{"Entrana", 2834, 3335}, {"Wilderness", 3100, 3650}, {"Zanaris", 2412, 4434},
			{"Prifddinas", 3264, 6065}, {"Hosidius", 1744, 3517}, {"Port Piscarilius", 1803, 3748},
			{"Arceuus", 1700, 3870}, {"Lovakengj", 1500, 3800}, {"Shayzien", 1500, 3600},
			{"Civitas illa Fortis", 1680, 3130}, {"Fossil Island", 3725, 3800}, {"Mos Le'Harmless", 3680, 2970},
			{"Nardah", 3428, 2892}, {"Pollnivneach", 3359, 2970}, {"Sophanem", 3300, 2780},
			{"Barbarian Outpost", 2536, 3572}, {"Port Khazard", 2659, 3157}, {"Crandor", 2850, 3240},
			{"Ape Atoll", 2760, 2780}, {"Kebos Lowlands", 1290, 3680},
		};
		for (Object[] c : centres)
		{
			CENTRES.put((String) c[0], new int[]{(Integer) c[1], (Integer) c[2]});
		}
	}

	/** How a shop page's opening says it's locked: "accessible to players during and after the X quest". */
	static final Pattern LOCKED_SHOP = Pattern.compile("(?i)(?:accessible|available|access)[^.]{0,60}\\b(?:during|after)\\b[^.]{0,60}quest"
		+ "|quest must be (?:completed|started)|must (?:complete|have completed)|only (?:be )?(?:accessible|available) (?:to|after|during)");

	/** Pages for other game modes (Leagues, Deadman), whose shops and drops aren't in the normal game. */
	static final Pattern OTHER_GAME_MODE = Pattern.compile("(?i)\\b(league|deadman)\\b");

	/** How close a shop has to be to a town's centre, in tiles, to be listed under that town. */
	static final double NEAR_TOWN = 120;

	/** A map coordinate in a location template's unnamed parameters: "3176,3317" or "x:3176,y:3317". */
	static final Pattern COORD = Pattern.compile("(?:x:)?\\s*(\\d{3,5})\\s*,\\s*(?:y:)?\\s*(\\d{3,5})");

	/** Templates that list where something is on the map. */
	static final String[] LOCATION_TEMPLATES = {"LocLine", "ObjectLocLine", "ObjectSpawnLine"};

	/** A named place with a map position (0, 0 when unknown). */
	static final class Place
	{
		final String name;
		final int x;
		final int y;
		final int spots;

		Place(String name, int x, int y, int spots)
		{
			this.name = name;
			this.x = x;
			this.y = y;
			this.spots = spots;
		}
	}

	/** Ground spawns from {{ItemSpawnLine}} calls on an item page. Coordinates count as spawn spots. */
	static List<Planner.Source> spawns(String itemPage)
	{
		List<Planner.Source> out = new ArrayList<>();
		for (Place place : places(itemPage, "ItemSpawnLine"))
		{
			out.add(new Planner.Source("Spawn", place.name, area(place.name), count(place.spots, "spot"), 1, place.x, place.y));
		}
		return out;
	}

	/** Shops from a bucket('storeline') response. */
	static List<Planner.Source> shops(JsonObject response)
	{
		List<Planner.Source> out = new ArrayList<>();
		for (JsonObject row : rows(response))
		{
			String shop = clean(str(row, "sold_by"));
			if (OTHER_GAME_MODE.matcher(shop).find())
			{
				continue;
			}
			String price = str(row, "store_sell_price");
			String currency = str(row, "store_currency");
			String location = clean(str(json(str(row, "sold_item_json")), "Location"));
			boolean gp = currency.isEmpty() || currency.equalsIgnoreCase("coins");
			String detail = price.isEmpty() ? "" : price + " " + (gp ? "gp" : currency.toLowerCase());
			String area = area(location.isEmpty() ? shop : location);
			int[] centre = centre(area);
			out.add(new Planner.Source("Shop", shop, area, detail, 1, centre[0], centre[1]));
		}
		return out;
	}

	/**
	 * Moves shops to where they really are, from the map on their own page, e.g. {{Map|x=3302|y=3492}}.
	 * A shop near a known town joins that town's section; one in an unknown place keeps its own name.
	 * Locked shops get what unlocks them, from their own page and their guild's ({@code guildPages}).
	 */
	static List<Planner.Source> placeShops(List<Planner.Source> sources, Map<String, String[]> shopPages,
		Map<String, String[]> guildPages)
	{
		List<Planner.Source> out = new ArrayList<>();
		for (Planner.Source s : sources)
		{
			String[] page = "Shop".equals(s.type) ? shopPages.get(s.where) : null;
			if (page == null)
			{
				out.add(s);
				continue;
			}
			int[] at = mapPosition(page[1]);
			int x = at == null ? s.x : at[0];
			int y = at == null ? s.y : at[1];
			String area = s.area;
			if (at != null && centre(area)[0] == 0)
			{
				String town = nearestArea(x, y);
				int[] c = centre(town);
				if (Math.hypot(c[0] - x, c[1] - Planner.surfaceY(y)) < NEAR_TOWN)
				{
					area = town;
				}
			}

			// What unlocks it: quests named where the page says it's locked, and the guild's own requirements
			List<String> requires = new ArrayList<>();
			List<String> said = new ArrayList<>();
			String opening = opening(page[1]);
			Matcher lock = LOCKED_SHOP.matcher(opening);
			boolean questLocked = lock.find();
			if (questLocked)
			{
				String sentence = sentenceAround(opening, lock.start());
				String prefix = sentence.toLowerCase().contains("during") ? "started:" : "quest:";
				Matcher link = ITEM.matcher(sentence);
				while (link.find())
				{
					String quest = title((link.group(1) != null ? link.group(1) : link.group(2)).trim());
					if (!quest.equalsIgnoreCase("quest") && !quest.equalsIgnoreCase("quests"))
					{
						requires.add(prefix + quest);
						said.add(quest);
					}
				}
			}
			String guild = guildOf(page[1]);
			String[] guildPage = guild == null ? null : guildPages.get(guild);
			if (guildPage != null)
			{
				for (String r : entryRequirements(guildPage[1]))
				{
					requires.add(r);
					String[] p = r.split(":", 3);
					said.add(p[0].equals("skill") ? p[2] + " " + p[1] : p[0].equals("quest") ? p[1] : "other requirements");
				}
				String wear = wearToEnter(guildPage[1]);
				if (wear != null)
				{
					said.add("wear a " + wear);
				}
			}
			if (guild != null)
			{
				area = guild; // its own stop: you go inside for it
			}
			boolean gated = questLocked || guild != null;
			if (gated && requires.isEmpty())
			{
				requires.add("unknown"); // locked, but the wiki doesn't say how in a way we can read
			}
			String entry = said.isEmpty() ? (guild != null ? "Inside the " + guild : "")
				: (guild != null ? guild + ": " : "Needs ") + String.join(", ", said);
			out.add(new Planner.Source(s.type, s.where, area, s.detail, s.odds, x, y, gated, requires, entry));
		}
		return out;
	}

	/** The guild a shop is in, from its location: "[[Cooks' Guild]]" gives "Cooks' Guild". */
	static String guildOf(String shopPage)
	{
		Matcher location = Pattern.compile("(?im)^\\|\\s*location\\d?\\s*=(.*)$").matcher(shopPage);
		if (!location.find())
		{
			return null;
		}
		Matcher link = Pattern.compile("\\[\\[([^\\]|#]*[Gg]uild[^\\]|#]*)").matcher(location.group(1));
		return link.find() ? title(link.group(1).trim()) : null;
	}

	/**
	 * A guild's entry requirements from its infobox: "skill:Cooking:32" for {{SCP|Cooking|32}} and
	 * "quest:Legends' Quest" for {{SCP|Quest}} [[Legends' Quest]]. Anything else, such as "32 Quest points"
	 * or a combined level, adds "unknown".
	 */
	static List<String> entryRequirements(String guildPage)
	{
		List<String> out = new ArrayList<>();
		Matcher param = Pattern.compile("(?im)^\\|\\s*requirements?\\s*=(.*)$").matcher(guildPage);
		if (!param.find())
		{
			return out;
		}
		String rest = param.group(1);
		Matcher skill = Pattern.compile("\\{\\{SCP\\|(\\w+)\\|(\\d+)[^}]*\\}\\}").matcher(rest);
		while (skill.find())
		{
			out.add("skill:" + skill.group(1) + ":" + skill.group(2));
		}
		rest = skill.replaceAll("");
		Matcher quest = Pattern.compile("\\{\\{SCP\\|Quest[^}]*\\}\\}\\s*\\[\\[([^\\]|#]+)[^\\]]*\\]\\]").matcher(rest);
		while (quest.find())
		{
			out.add("quest:" + title(quest.group(1).trim()));
		}
		rest = quest.replaceAll("");
		if (rest.replaceAll("[^A-Za-z0-9]", "").length() > 0)
		{
			out.add("unknown");
		}
		return out;
	}

	/** What a guild's opening says you must wear to get in: "chef's hat" from "must wear ... a [[chef's hat]]". */
	static String wearToEnter(String guildPage)
	{
		String opening = opening(guildPage);
		int wear = opening.toLowerCase().indexOf("must wear");
		if (wear < 0)
		{
			return null;
		}
		Matcher link = ITEM.matcher(opening.substring(wear));
		return link.find() ? (link.group(1) != null ? link.group(1) : link.group(2)).trim().toLowerCase() : null;
	}

	/** The first 800 characters from the line that names the page in bold. */
	static String opening(String page)
	{
		Matcher lead = Pattern.compile("(?m)^[^{|}=\\[\\n][^\\n]*'''").matcher(page);
		return lead.find() ? page.substring(lead.start(), Math.min(page.length(), lead.start() + 800)) : "";
	}

	/** The sentence of {@code text} that contains position {@code at}. */
	static String sentenceAround(String text, int at)
	{
		int start = text.lastIndexOf(". ", at) + 1;
		int end = text.indexOf(". ", at);
		return text.substring(start, end < 0 ? text.length() : end);
	}

	/** First position of the first {{Map}} on a page: named x= and y=, or a "3210,3252" pair. */
	static int[] mapPosition(String page)
	{
		int start = page.indexOf("{{Map");
		if (start < 0)
		{
			return null;
		}
		int end = page.indexOf("}}", start);
		String map = page.substring(start, end < 0 ? page.length() : end);
		Matcher x = Pattern.compile("\\|\\s*x\\s*=\\s*(\\d{3,5})").matcher(map);
		Matcher y = Pattern.compile("\\|\\s*y\\s*=\\s*(\\d{3,5})").matcher(map);
		if (x.find() && y.find())
		{
			return new int[]{Integer.parseInt(x.group(1)), Integer.parseInt(y.group(1))};
		}
		Matcher pair = COORD.matcher(map);
		return pair.find() ? new int[]{Integer.parseInt(pair.group(1)), Integer.parseInt(pair.group(2))} : null;
	}

	/** Monster drops from a bucket('dropsline') response, best odds first. */
	static List<Planner.Source> drops(JsonObject response)
	{
		List<Planner.Source> out = new ArrayList<>();
		for (JsonObject row : rows(response))
		{
			String monster = clean(str(row, "page_name"));
			if (OTHER_GAME_MODE.matcher(monster).find())
			{
				continue;
			}
			String rarity = str(json(str(row, "drop_json")), "Rarity");
			out.add(new Planner.Source("Drop", monster, "Kill: " + monster, rarity, odds(rarity)));
		}
		out.sort((a, b) -> Double.compare(b.odds, a.odds));
		return out;
	}

	/** Where a monster, rock or tree can be found, from the location templates on its page. */
	static List<Place> places(String page)
	{
		return places(page, LOCATION_TEMPLATES);
	}

	/**
	 * Places from location templates, merged by name. Position is the first coordinate given, or the
	 * area's centre when there is none; spots counts every coordinate.
	 */
	static List<Place> places(String page, String... templateNames)
	{
		Map<String, Place> out = new LinkedHashMap<>();
		for (String name : templateNames)
		{
			for (Map<String, String> p : templates(page, name))
			{
				String loc = clean(p.getOrDefault("location", p.getOrDefault("loc", "")));
				if (loc.isEmpty())
				{
					continue;
				}
				int spots = 0;
				int[] first = null;
				for (Map.Entry<String, String> param : p.entrySet())
				{
					if (!param.getKey().matches("\\d+"))
					{
						continue; // coordinates are the unnamed parameters
					}
					Matcher m = COORD.matcher(param.getValue());
					while (m.find())
					{
						spots++;
						if (first == null)
						{
							first = new int[]{Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2))};
						}
					}
				}
				int[] pos = first != null ? first : centre(area(loc));
				Place old = out.get(loc);
				out.put(loc, new Place(loc, old != null ? old.x : pos[0], old != null ? old.y : pos[1],
					Math.max(1, spots) + (old != null ? old.spots : 0)));
			}
		}
		return new ArrayList<>(out.values());
	}

	/**
	 * The page listing where an item is mined or chopped, if it's that kind of item:
	 * "Iron ore" is mined at "Iron rocks", "Clay" at "Clay rocks", "Oak logs" chopped from "Oak tree".
	 */
	static String gatheringPage(String item)
	{
		if (item.endsWith(" ore"))
		{
			return item.substring(0, item.length() - 4) + " rocks";
		}
		if (item.equals("Clay") || item.equals("Coal"))
		{
			return item + " rocks";
		}
		if (item.equals("Logs"))
		{
			return "Tree";
		}
		if (item.endsWith(" logs"))
		{
			return item.substring(0, item.length() - 5) + " tree";
		}
		return null;
	}

	/** Mining or woodcutting spots for an item, from its rock or tree page. */
	static List<Planner.Source> gathering(String item, String objectPage)
	{
		boolean tree = !item.endsWith(" ore") && !item.equals("Clay") && !item.equals("Coal");
		List<Planner.Source> out = new ArrayList<>();
		for (Place place : places(objectPage))
		{
			out.add(new Planner.Source(tree ? "Chop" : "Mine", place.name, area(place.name),
				count(place.spots, tree ? "tree" : "rock"), 1, place.x, place.y));
		}
		return out;
	}

	/**
	 * Splits each drop into one source per place the monster lives, so drops group by area like shops do.
	 * Monsters with no known location keep a "Kill: monster" group of their own. Drops from scenery
	 * (bushes, plants, crates; titles in {@code scenery}) become "Pick" sources, since there's nothing to kill.
	 */
	static List<Planner.Source> placeDrops(List<Planner.Source> drops, Map<String, List<Place>> monsterPlaces, Set<String> scenery)
	{
		List<Planner.Source> out = new ArrayList<>();
		for (Planner.Source drop : drops)
		{
			boolean pick = scenery.contains(drop.where);
			String type = pick ? "Pick" : "Drop";
			String name = drop.where.replace(" (scenery)", "");
			List<Place> places = monsterPlaces.getOrDefault(drop.where, new ArrayList<>());
			if (places.isEmpty())
			{
				out.add(new Planner.Source(type, name, pick ? area(name) : drop.area, drop.detail, drop.odds));
			}
			for (Place place : places)
			{
				out.add(new Planner.Source(type, name + " at " + place.name, area(place.name), drop.detail,
					drop.odds, place.x, place.y));
			}
		}
		return out;
	}

	/** Whether a page is scenery you search or pick from, rather than a monster. */
	static boolean isScenery(String page)
	{
		return page.contains("{{Infobox Scenery") && !page.contains("{{Infobox Monster");
	}

	/** The known area whose centre is closest to a world position, or null when the position is unknown. */
	static String nearestArea(int x, int y)
	{
		if (x <= 0)
		{
			return null;
		}
		return CENTRES.entrySet().stream()
			.min(Comparator.comparingDouble(e -> Math.hypot(e.getValue()[0] - x, e.getValue()[1] - Planner.surfaceY(y))))
			.map(Map.Entry::getKey)
			.orElse(null);
	}

	/** Centre of a named area in world tiles, or {0, 0} when it isn't one we know. */
	static int[] centre(String area)
	{
		return CENTRES.getOrDefault(area, new int[]{0, 0});
	}

	static String count(int n, String noun)
	{
		return n + " " + noun + (n == 1 ? "" : "s");
	}

	/** Rough chance per kill from the wiki's rarity text. */
	static double odds(String rarity)
	{
		Matcher m = FRACTION.matcher(rarity);
		if (m.find())
		{
			double d = Double.parseDouble(m.group(2).replace(",", ""));
			return d == 0 ? 0 : Double.parseDouble(m.group(1).replace(",", "")) / d;
		}
		switch (rarity.trim().toLowerCase())
		{
			case "always":
				return 1;
			case "common":
				return 1 / 8.0;
			case "uncommon":
				return 1 / 32.0;
			case "rare":
				return 1 / 128.0;
			case "very rare":
				return 1 / 512.0;
			default:
				return 0;
		}
	}

	/** Groups a free text location under a known area, or uses its first part as the area. */
	static String area(String location)
	{
		String lower = location.toLowerCase();
		String best = null;
		int bestLen = 0;
		for (String[] a : AREAS)
		{
			if (lower.contains(a[0].toLowerCase()) && a[0].length() > bestLen)
			{
				best = a[1];
				bestLen = a[0].length();
			}
		}
		if (best != null)
		{
			return best;
		}
		String head = location.split("[(,\\-–]")[0].trim();
		return head.isEmpty() ? "Elsewhere" : head;
	}

	private SourceParser()
	{
	}
}
