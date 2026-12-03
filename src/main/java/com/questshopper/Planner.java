package com.questshopper;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Turns "what the quests need" + "what you have" + "where items come from" into a route:
 * each item is collected at the source closest to the places you're already going,
 * and the areas are listed in the order you'd walk them.
 */
final class Planner
{
	/** Choice value meaning "buy this on the Grand Exchange". */
	static final String GE = "GE";

	/** Choice value meaning "make this from its materials". */
	static final String MAKE = "Make";

	/** Tradeable drops needing more than ~10 kills each go to the GE by default instead of being farmed. */
	private static final double WORTH_FARMING = 1 / 10.0;

	/** A tradeable item whose best source is further than this (in tiles, with penalties), or has no known position, is bought instead. */
	private static final double TOO_FAR = 250;

	/** Distance used for sources with no known position, so they lose to anything on the map. */
	private static final double UNKNOWN_DISTANCE = 1000;

	/** Words in a location that suggest you can't just walk in. */
	private static final Pattern RESTRICTED = Pattern.compile(
		"(?i)\\b(locked|keys?|requires?|required|only (?:after|during)|after (?:completing|starting)|during .*quest|guild|minigame|members only)\\b");

	/** Extra cost for spots that may be locked, so open ones are preferred. */
	private static final double MAYBE_LOCKED = 300;

	/** Cost of waiting once for ground spawns to come back, in tiles of walking. */
	private static final double RESPAWN_WAIT = 50;

	/** Extra cost for the Wilderness, so it's only used when nothing else is close. */
	private static final double WILDERNESS = 500;

	/** Pull towards areas that supply several items, for when there's no start position to measure from. */
	private static final double SHARED_AREA_BONUS = 30;

	private Planner()
	{
	}

	/** Walking cost between two world points, in tiles. */
	interface Walk
	{
		double between(int fromX, int fromY, int toX, int toY);
	}

	/** Straight line on the world map, with dungeons moved up to the land above them. Ignores walls. */
	static final Walk STRAIGHT = (fromX, fromY, toX, toY) -> Math.hypot(fromX - toX, surfaceY(fromY) - surfaceY(toY));

	/** Underground areas sit 6400 tiles north of the land above them on the world map. */
	static int surfaceY(int y)
	{
		return y > 6400 ? y - 6400 : y;
	}

	/** One way of getting an item: a shop, a ground spawn, a rock or tree, or a monster drop. */
	static final class Source
	{
		final String type;   // "Shop", "Spawn", "Mine", "Chop" or "Drop"
		final String where;  // shop name, spawn location, rock/tree location, or "monster at place"
		final String area;   // section this source is grouped under
		final String detail; // price, number of spawn spots or rocks, or drop rate
		final double odds;   // chance per kill for drops, 1 otherwise
		final int x;         // world map position in tiles; 0 when unknown
		final int y;
		final boolean gated;        // its wiki page says it needs a quest, guild or minigame
		final List<String> requires; // what gets you in, when the wiki says: "skill:Cooking:32", "quest:Legends' Quest"
		final String entry;          // the same for people: "Cooks' Guild: 32 Cooking, wear a chef's hat"

		Source(String type, String where, String area, String detail, double odds, int x, int y)
		{
			this(type, where, area, detail, odds, x, y, false, new ArrayList<>(), "");
		}

		Source(String type, String where, String area, String detail, double odds, int x, int y,
			boolean gated, List<String> requires, String entry)
		{
			this.gated = gated;
			this.requires = requires;
			this.entry = entry;
			this.type = type;
			this.where = where;
			this.area = area;
			this.detail = detail;
			this.odds = odds;
			this.x = x;
			this.y = y;
		}

		Source(String type, String where, String area, String detail, double odds)
		{
			this(type, where, area, detail, odds, 0, 0);
		}

		/** This source with its lock cleared, once the player is known to meet what it needs. */
		Source unlocked()
		{
			return new Source(type, where, area, detail, odds, x, y, false, requires, entry);
		}

		/** The price in gp at a shop that takes coins ("30 gp"), or -1. */
		long gpEach()
		{
			Matcher m = Pattern.compile("^([\\d,]+) gp$").matcher(detail);
			return "Shop".equals(type) && m.find() ? Long.parseLong(m.group(1).replace(",", "")) : -1;
		}

		boolean isDrop()
		{
			return "Drop".equals(type) || "Pick".equals(type); // both come and go by chance
		}

		/** The wiki's description hints the spot is locked or gated: a key, a quest, a minigame or a guild. */
		boolean mayBeLocked()
		{
			return gated || RESTRICTED.matcher(where).find();
		}

		boolean hasPosition()
		{
			return x > 0 && y > 0;
		}

		/** Stable id used to save the player's chosen source. */
		String key()
		{
			return type + ": " + where;
		}
	}

	/** One item on the list. */
	static final class Line
	{
		final String item;
		final int need;
		final int have;
		final Set<String> quests;
		final List<Source> sources;
		final long price; // GE price each, -1 when untradeable or unknown
		Source chosen;    // null when bought on the GE or no source is known
		boolean ge;

		Line(String item, int need, int have, Set<String> quests, List<Source> sources, long price)
		{
			this.item = item;
			this.need = need;
			this.have = have;
			this.quests = quests;
			this.sources = sources;
			this.price = price;
		}

		int missing()
		{
			return Math.max(0, need - have);
		}

		boolean tradeable()
		{
			return price >= 0;
		}
	}

	/** A titled group of lines, e.g. "Lumbridge" or "Grand Exchange". */
	static final class Section
	{
		final String title;
		final List<Line> lines = new ArrayList<>();
		int x;
		int y;

		Section(String title)
		{
			this.title = title;
		}
	}

	static final class Plan
	{
		final List<Section> areas = new ArrayList<>(); // in walking order
		final Section ge = new Section("Grand Exchange");
		final Section nowhere = new Section("No source found");
		final List<Line> done = new ArrayList<>();
		Line coins;
		long geTotal;
		/** For "any type" items, the type the list suggests getting, e.g. "Nails (any type)" to "Bronze nails". */
		final Map<String, String> typeToGet = new HashMap<>();
		/** Items cheaper to make than buy, to a short description of how. */
		final Map<String, String> cheaperToMake = new HashMap<>();
		/** Items the player chose to make, to how: "10 × Plank: 10 Logs, 1,000 gp · Sawmill". */
		final Map<String, String> making = new LinkedHashMap<>();
		/** The walks the route was decided on, as {fromX, fromY, toX, toY}; worth measuring properly. */
		final List<int[]> legs = new ArrayList<>();
	}

	/**
	 * Builds the shopping list as a route.
	 *
	 * @param need      item name to total quantity needed across all chosen quests
	 * @param questsFor item name to the quests that need it
	 * @param have      lower case item name to quantity held (bank + inventory + worn)
	 * @param sources   item name to every known way of getting it
	 * @param prices    item name to GE price; missing means untradeable
	 * @param choices   item name to the player's override: {@link #GE} or a {@link Source#key()}
	 * @param startX    player's world x, or 0 when unknown
	 * @param startY    player's world y, or 0 when unknown
	 * @return areas in walking order from the start, then the GE list and its gold total
	 */
	static Plan plan(Map<String, Integer> need, Map<String, Set<String>> questsFor, Map<String, Integer> have,
		Map<String, List<Source>> sources, Map<String, Long> prices, Map<String, String> choices, int startX, int startY)
	{
		return plan(need, questsFor, have, sources, prices, choices, startX, startY, STRAIGHT);
	}

	/** As above, measuring distances with {@code walk}. */
	static Plan plan(Map<String, Integer> need, Map<String, Set<String>> questsFor, Map<String, Integer> have,
		Map<String, List<Source>> sources, Map<String, Long> prices, Map<String, String> choices, int startX, int startY,
		Walk walk)
	{
		Plan plan = new Plan();
		List<Line> missing = new ArrayList<>();

		for (Map.Entry<String, Integer> e : need.entrySet())
		{
			String item = e.getKey();
			Line line = new Line(item, e.getValue(), have.getOrDefault(item.toLowerCase(), 0),
				questsFor.getOrDefault(item, new TreeSet<>()), sources.getOrDefault(item, new ArrayList<>()),
				prices.getOrDefault(item, -1L));

			if (item.equalsIgnoreCase("Coins"))
			{
				plan.coins = line;
			}
			else if (line.missing() == 0)
			{
				plan.done.add(line);
			}
			else
			{
				missing.add(line);
			}
		}

		// With no start position to measure from, lean towards areas that supply several items
		Map<String, Integer> areaScore = new HashMap<>();
		if (startX == 0)
		{
			missing.forEach(line -> line.sources.stream().map(s -> s.area).distinct()
				.forEach(a -> areaScore.merge(a, 1, Integer::sum)));
		}

		// Places already on the route. Items with the fewest choices go first, so they fix the stops
		// that more flexible items then fit around.
		List<int[]> stops = new ArrayList<>();
		if (startX > 0)
		{
			stops.add(new int[]{startX, startY});
		}
		missing.sort(Comparator.comparingLong((Line l) -> l.sources.stream().map(s -> s.area).distinct().count())
			.thenComparing(l -> l.item));
		for (Line line : missing)
		{
			choose(line, choices.get(line.item), stops, areaScore, walk);
			if (line.chosen != null && line.chosen.hasPosition())
			{
				Source at = line.chosen;
				stops.stream().min(Comparator.comparingDouble(p -> walk.between(p[0], p[1], at.x, at.y)))
					.ifPresent(p -> plan.legs.add(new int[]{p[0], p[1], at.x, at.y}));
				stops.add(new int[]{at.x, at.y});
			}
		}

		Map<String, Section> byArea = new LinkedHashMap<>();
		for (Line line : missing)
		{
			if (line.ge)
			{
				plan.ge.lines.add(line);
				plan.geTotal += line.price * line.missing();
			}
			else if (line.chosen == null)
			{
				plan.nowhere.lines.add(line);
			}
			else
			{
				Section section = byArea.computeIfAbsent(line.chosen.area, Section::new);
				section.lines.add(line);
				if (section.x == 0 && line.chosen.hasPosition())
				{
					section.x = line.chosen.x;
					section.y = line.chosen.y;
				}
			}
		}

		plan.areas.addAll(walkingOrder(new ArrayList<>(byArea.values()), startX, startY, walk, plan.legs));
		for (Section s : plan.areas)
		{
			s.lines.sort(Comparator.comparing(l -> l.item));
		}
		return plan;
	}

	/** Applies the player's choice if it's still valid, otherwise picks the source that fits the route best. */
	private static void choose(Line line, String choice, List<int[]> stops, Map<String, Integer> areaScore, Walk walk)
	{
		if (GE.equals(choice) && line.tradeable())
		{
			line.ge = true;
			return;
		}
		for (Source s : line.sources)
		{
			if (s.key().equals(choice))
			{
				line.chosen = s;
				return;
			}
		}

		// A shop dearer than the GE is never picked for a tradeable item; it stays under "Other places"
		Source best = line.sources.stream()
			.filter(s -> !line.tradeable() || s.gpEach() < 0 || s.gpEach() <= line.price)
			.min(Comparator.comparingDouble((Source s) -> cost(s, line.missing(), stops, areaScore, walk)).thenComparing(s -> s.key()))
			.orElse(null);
		boolean poorDrop = best != null && best.isDrop() && best.odds < WORTH_FARMING;
		boolean farAway = best != null && (!best.hasPosition() || cost(best, line.missing(), stops, areaScore, walk) > TOO_FAR);
		if (line.tradeable() && (best == null || poorDrop || farAway))
		{
			line.ge = true;
			return;
		}
		line.chosen = best;
	}

	/**
	 * Detour from the nearest stop, plus penalties for slow methods (rare drops, spawns that take time to
	 * come back), spots that may be locked, and the Wilderness, where other players can attack you.
	 */
	static double cost(Source s, int amount, List<int[]> stops, Map<String, Integer> areaScore, Walk walk)
	{
		double detour = !s.hasPosition() ? UNKNOWN_DISTANCE
			: stops.stream().mapToDouble(p -> walk.between(p[0], p[1], s.x, s.y)).min().orElse(0);
		double slowness = 0;
		if (s.isDrop())
		{
			slowness = Math.min(300, 8 * amount / Math.max(s.odds, 1e-6)); // about 8 tiles' worth of time per kill
		}
		else if ("Spawn".equals(s.type))
		{
			// Each spot gives one; every round after the first is a wait for respawns
			int spots = Math.max(1, leadingNumber(s.detail));
			slowness = 10 + RESPAWN_WAIT * ((amount + spots - 1) / spots - 1);
		}
		double danger = s.area.equals("Wilderness") || s.where.contains("Wilderness") ? WILDERNESS : 0;
		double locked = s.mayBeLocked() ? MAYBE_LOCKED : 0;
		return detour + slowness + danger + locked - SHARED_AREA_BONUS * areaScore.getOrDefault(s.area, 0);
	}

	/** The number a detail starts with: 2 for "2 spots", 0 when there isn't one. */
	private static int leadingNumber(String detail)
	{
		Matcher m = Pattern.compile("^\\s*(\\d+)").matcher(detail);
		return m.find() ? Integer.parseInt(m.group(1)) : 0;
	}

	/** Orders areas by always walking to the nearest unvisited one; areas with no position go last. */
	private static List<Section> walkingOrder(List<Section> areas, int startX, int startY, Walk walk, List<int[]> legs)
	{
		List<Section> route = new ArrayList<>();
		List<Section> placed = new ArrayList<>();
		List<Section> unplaced = new ArrayList<>();
		areas.forEach(s -> (s.x > 0 ? placed : unplaced).add(s));

		int x = startX;
		int y = startY;
		if (x == 0 && !placed.isEmpty())
		{
			// No start position: begin at the area with the most items
			Section biggest = placed.stream().max(Comparator.comparingInt(s -> s.lines.size())).get();
			x = biggest.x;
			y = biggest.y;
		}
		while (!placed.isEmpty())
		{
			int fromX = x;
			int fromY = y;
			Section next = placed.stream()
				.min(Comparator.comparingDouble(s -> walk.between(fromX, fromY, s.x, s.y)))
				.get();
			legs.add(new int[]{fromX, fromY, next.x, next.y});
			placed.remove(next);
			route.add(next);
			x = next.x;
			y = next.y;
		}
		unplaced.sort(Comparator.comparingInt((Section s) -> -s.lines.size()).thenComparing(s -> s.title));
		route.addAll(unplaced);
		return route;
	}
}
