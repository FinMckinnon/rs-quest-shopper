package com.questshopper;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import net.runelite.api.coords.WorldPoint;
import net.runelite.client.eventbus.EventBus;
import net.runelite.client.events.PluginMessage;

/**
 * Walking distances from the Shortest Path plugin, which knows about walls, rivers, doors, agility
 * shortcuts and the player's unlocks. Without it, or until it answers, distances are straight lines.
 *
 * Answers arrive later, so the route is planned with what's known, the legs it was decided on are
 * asked about, and the route is planned again once they're answered.
 */
class Walking implements Planner.Walk
{
	private static final String NAMESPACE = "shortestpath";

	/** Cost used when Shortest Path can't find a way there at all. */
	private static final double NO_WAY = 2000;

	/** Most questions sent per plan, so a long list doesn't flood Shortest Path. */
	private static final int MAX_QUESTIONS = 40;

	/** A question with no answer after this long is asked again. */
	private static final long ANSWER_TIMEOUT_MS = 30_000;

	private final EventBus eventBus;

	/** Leg key to walking cost in ticks (one tile walked is one tick). */
	private final Map<String, Double> known = new ConcurrentHashMap<>();

	/** Leg key to when it was asked. */
	private final Map<String, Long> asked = new ConcurrentHashMap<>();

	/** Set when an answer arrives; the plugin replans on the next tick and clears it. */
	volatile boolean answered;

	Walking(EventBus eventBus)
	{
		this.eventBus = eventBus;
	}

	@Override
	public double between(int fromX, int fromY, int toX, int toY)
	{
		Double cost = known.get(key(fromX, fromY, toX, toY));
		return cost != null ? cost : Planner.STRAIGHT.between(fromX, fromY, toX, toY);
	}

	/** True when questions have gone unanswered for a while, so Shortest Path probably isn't installed. */
	boolean unanswered()
	{
		long now = System.currentTimeMillis();
		return known.isEmpty() && asked.values().stream().anyMatch(when -> now - when > 10_000);
	}

	/** Asks Shortest Path about every leg it hasn't measured yet. */
	void ask(List<int[]> legs)
	{
		long now = System.currentTimeMillis();
		int sent = 0;
		for (int[] leg : legs)
		{
			String key = key(leg[0], leg[1], leg[2], leg[3]);
			Long when = asked.get(key);
			if (known.containsKey(key) || when != null && now - when < ANSWER_TIMEOUT_MS)
			{
				continue;
			}
			if (sent++ == MAX_QUESTIONS)
			{
				return;
			}
			asked.put(key, now);
			Map<String, Object> data = new HashMap<>();
			data.put("id", key);
			data.put("start", new WorldPoint(leg[0], leg[1], 0));
			data.put("target", new WorldPoint(leg[2], leg[3], 0));
			eventBus.post(new PluginMessage(NAMESPACE, "query", data));
		}
	}

	/** Stores Shortest Path's answer to one of our questions. */
	void onPluginMessage(PluginMessage message)
	{
		if (!NAMESPACE.equals(message.getNamespace()) || !"result".equals(message.getName()))
		{
			return;
		}
		Object id = message.getData().get("id");
		if (!(id instanceof String) || !asked.containsKey(id))
		{
			return; // someone else's question
		}
		Object reached = message.getData().get("reached");
		Object cost = message.getData().get("cost");
		String reason = String.valueOf(message.getData().get("reason"));
		if (Boolean.TRUE.equals(reached) && cost instanceof Integer && (Integer) cost >= 0)
		{
			known.put((String) id, ((Integer) cost).doubleValue());
		}
		else if ("SEARCH_EXHAUSTED".equals(reason))
		{
			known.put((String) id, NO_WAY);
		}
		else
		{
			return; // cancelled or failed; asked again after the timeout
		}
		answered = true;
	}

	/** Same key both ways round: a walk there costs about the same as the walk back. */
	static String key(int fromX, int fromY, int toX, int toY)
	{
		boolean swap = fromX > toX || fromX == toX && fromY > toY;
		return swap ? toX + "," + toY + ">" + fromX + "," + fromY : fromX + "," + fromY + ">" + toX + "," + toY;
	}
}
