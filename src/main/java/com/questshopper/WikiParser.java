package com.questshopper;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.questshopper.SourceParser.*;

/**
 * Turns OSRS Wiki API responses and page wikitext into plain data.
 */
final class WikiParser
{
	/** {{SCP|Mining|15}} skill requirement. */
	static final Pattern SCP = Pattern.compile("\\{\\{\\s*SCP\\s*\\|\\s*([A-Za-z]+)\\s*\\|\\s*(\\d+)", Pattern.CASE_INSENSITIVE);

	/** [[Item]], [[Item|text]], {{plink|Item}} (and plinkp/plinkt), or {{Coins|100}}. */
	static final Pattern ITEM = Pattern.compile(
		"\\[\\[([^\\]|#]+)[^\\]]*\\]\\]"
			+ "|\\{\\{\\s*plink\\w*\\s*\\|\\s*([^|}]+)[^}]*\\}\\}"
			+ "|\\{\\{\\s*coins\\s*\\|\\s*([\\d,]+)\\s*\\}\\}", Pattern.CASE_INSENSITIVE);

	/** A whole number such as "16" or "1,000". */
	static final Pattern NUMBER = Pattern.compile("\\b(\\d{1,3}(?:,\\d{3})+|\\d+)\\b");

	/** "1/128", "2.5/128", "1/5,000". */
	static final Pattern FRACTION = Pattern.compile("([\\d.,]+)\\s*/\\s*([\\d.,]+)");

	/** Words that make the link after them context rather than another item: "for the", "to", "from". */
	static final Pattern CONTEXT_BEFORE = Pattern.compile(
		"(?i)\\b(?:for|to|from|at|in|on|near|with|by|using|during|of|cast)\\s+(?:the\\s+|a\\s+|an\\s+)?(?:[\\w']+\\s+){0,2}$");

	/** Item families ("Nails", "Pickaxe") have no infobox, or only a weapon group one. */
	static final Pattern NOT_A_CATEGORY = Pattern.compile("\\{\\{\\s*Infobox (?!Weapon)");

	private WikiParser()
	{
	}

	/**
	 * Finds every call of a template and returns its parameters.
	 * Named params are keyed by lower case name; positional ones by "1", "2", ...
	 */
	static List<Map<String, String>> templates(String text, String name)
	{
		List<Map<String, String>> out = new ArrayList<>();
		String words = String.join("[ _]", Arrays.stream(name.split(" ")).map(Pattern::quote).toArray(String[]::new));
		Matcher open = Pattern.compile("\\{\\{\\s*" + words + "\\s*(?=[|}])", Pattern.CASE_INSENSITIVE).matcher(text);

		while (open.find())
		{
			// Walk to the matching "}}", splitting on top level "|" only (nested templates and links keep theirs)
			List<String> parts = new ArrayList<>();
			int depth = 1;
			int start = open.end();
			int i = open.end();
			while (i < text.length() && depth > 0)
			{
				if (text.startsWith("{{", i) || text.startsWith("[[", i))
				{
					depth++;
					i += 2;
				}
				else if (text.startsWith("}}", i) || text.startsWith("]]", i))
				{
					depth--;
					if (depth == 0)
					{
						parts.add(text.substring(start, i));
					}
					i += 2;
				}
				else
				{
					if (text.charAt(i) == '|' && depth == 1)
					{
						parts.add(text.substring(start, i));
						start = i + 1;
					}
					i++;
				}
			}

			Map<String, String> params = new LinkedHashMap<>();
			int pos = 1;
			for (String part : parts.subList(Math.min(1, parts.size()), parts.size()))
			{
				int eq = part.indexOf('=');
				boolean named = eq > 0 && !part.substring(0, eq).contains("{") && !part.substring(0, eq).contains("[");
				if (named)
				{
					params.put(part.substring(0, eq).trim().toLowerCase(), part.substring(eq + 1).trim());
				}
				else
				{
					params.put(String.valueOf(pos++), part.trim());
				}
			}
			out.add(params);
		}
		return out;
	}

	/** One required item from a quest: the wiki links that could be it, best first, and how many of each. */
	static final class QuestItem
	{
		final List<String> options;
		final List<Integer> quantities; // one per option
		final boolean givenInQuest;     // "(obtainable during the quest)": nothing to collect beforehand

		QuestItem(List<String> options, List<Integer> quantities, boolean givenInQuest)
		{
			this.options = options;
			this.quantities = quantities;
			this.givenInQuest = givenInQuest;
		}

		int qty()
		{
			return quantities.get(0);
		}
	}

	/**
	 * Bracketed notes that mean the quest hands the item over: "(obtainable during the quest)",
	 * "(obtained from Yarlo during the quest)". The note must start that way; a note that only mentions it
	 * later, like "(more are recommended ... obtainable from the Sawmill during the quest)", is about extras.
	 */
	static final Pattern GIVEN_IN_QUEST = Pattern.compile(
		"(?i)^\\s*(?:can be\\s+)?(obtain(?:able|ed)?|given|received|provided|found)\\b[^)]*\\bduring the quest");

	/** Wiki links and link-like templates, which may contain brackets that are part of a name. */
	static final Pattern LINK_OR_TEMPLATE = Pattern.compile("\\[\\[[^\\]]*\\]\\]|\\{\\{[^}]*\\}\\}");

	/**
	 * Items from a quest's "items" field, one bullet per line. Sub-bullets ("**") are skipped. Within a line:
	 * <ul>
	 * <li>text in brackets is an explanation and is ignored, except to notice "(obtainable during the quest)"</li>
	 * <li>the quantity is the number nearest before the item: "At least 16 [[nails]]" is 16</li>
	 * <li>"or", "e.g.", "such as" and "i.e." introduce alternatives to the first item, used when the first
	 * link isn't an item page (like the general "Nails" page); each keeps its own number if it has one</li>
	 * <li>other items on the line ("2 [[iron bar]]s and a [[hammer]]") are separate, one each</li>
	 * </ul>
	 */
	static List<QuestItem> questItems(String items)
	{
		List<QuestItem> out = new ArrayList<>();
		for (String raw : items.split("\n"))
		{
			String line = raw.trim();
			if (!line.startsWith("*") || line.startsWith("**"))
			{
				continue;
			}

			// Hide links while removing bracketed notes, so names like "Harralander potion (unf)" survive
			List<String> hidden = new ArrayList<>();
			Matcher link = LINK_OR_TEMPLATE.matcher(line.substring(1));
			StringBuffer masked = new StringBuffer();
			while (link.find())
			{
				hidden.add(link.group());
				link.appendReplacement(masked, "\u0000" + (hidden.size() - 1) + "\u0000");
			}
			link.appendTail(masked);

			String text = masked.toString();
			boolean givenInQuest = false;
			String before;
			do
			{
				before = text;
				Matcher note = Pattern.compile("\\(([^()]*)\\)").matcher(text);
				while (note.find())
				{
					givenInQuest |= GIVEN_IN_QUEST.matcher(note.group(1)).find();
				}
				text = text.replaceAll("\\([^()]*\\)", "");
			}
			while (!text.equals(before));
			for (int h = 0; h < hidden.size(); h++)
			{
				text = text.replace("\u0000" + h + "\u0000", hidden.get(h));
			}

			text = text.replace("'''", "").replace("''", ""); // bold and italics, so "'''or'''" still splits
			text = text.replaceAll("(\\d+)\\s+or\\s+\\d+", "$1"); // "2 or 4 iron bars": 2 is needed, the rest optional
			String[] chunks = text.split("(?i)\\s+or\\s+|,?\\s*\\be\\.g\\.,?\\s*|,?\\s*\\bsuch as\\s+|,?\\s*\\bi\\.e\\.,?\\s*");
			int mainQty = firstItemQty(chunks[0], 1);
			List<String> altNames = new ArrayList<>();
			List<Integer> altQtys = new ArrayList<>();
			for (int c = 1; c < chunks.length; c++)
			{
				Matcher alt = ITEM.matcher(chunks[c]);
				if (alt.find())
				{
					altNames.add(alt.group(3) != null ? "Coins" : title(alt.group(1) != null ? alt.group(1) : alt.group(2)));
					altQtys.add(alt.group(3) != null ? Integer.parseInt(alt.group(3).replace(",", ""))
						: lastNumber(chunks[c].substring(0, alt.start()), mainQty));
				}
			}

			Matcher m = ITEM.matcher(chunks[0]);
			boolean first = true;
			while (m.find())
			{
				String name = m.group(3) != null ? "Coins" : title(m.group(1) != null ? m.group(1) : m.group(2));
				if (name.contains(":"))
				{
					continue; // File:, Category:, etc.
				}
				if (!first && CONTEXT_BEFORE.matcher(chunks[0].substring(0, m.start())).find())
				{
					continue; // "coins for the [[toll gate]]": the link says what it's for, it isn't an item
				}
				int qty = m.group(3) != null ? Integer.parseInt(m.group(3).replace(",", "")) : first ? mainQty : 1;
				List<String> options = new ArrayList<>(List.of(name));
				List<Integer> quantities = new ArrayList<>(List.of(qty));
				if (first)
				{
					options.addAll(altNames);
					quantities.addAll(altQtys);
				}
				out.add(new QuestItem(options, quantities, givenInQuest));
				first = false;
			}
			if (first && !altNames.isEmpty())
			{
				out.add(new QuestItem(altNames, altQtys, givenInQuest));
			}
		}
		return out;
	}

	/** The number nearest before the first item link, e.g. 16 in "At least 16 [[nails]]". */
	static int firstItemQty(String text, int fallback)
	{
		Matcher m = ITEM.matcher(text);
		return lastNumber(m.find() ? text.substring(0, m.start()) : text, fallback);
	}

	/** The last whole number in some text, or the fallback when there's none. */
	static int lastNumber(String text, int fallback)
	{
		Matcher m = NUMBER.matcher(text);
		int found = fallback;
		while (m.find())
		{
			found = Integer.parseInt(m.group(1).replace(",", ""));
		}
		return found;
	}

	/** Skill levels from a quest's "requirements" field, e.g. {{SCP|Mining|15}}. */
	static Map<String, Integer> questSkills(String requirements)
	{
		Map<String, Integer> out = new HashMap<>();
		Matcher m = SCP.matcher(requirements);
		while (m.find())
		{
			out.merge(title(m.group(1)), Integer.parseInt(m.group(2)), Math::max);
		}
		return out;
	}


	/** Tools that quests use but don't use up. Anything with combat bonuses (worn gear) counts too. */
	static final Pattern TOOL = Pattern.compile(
		"(?i)^(hammer|saw|chisel|knife|needle|tinderbox|spade|shears|pestle and mortar|glassblowing pipe|"
			+ "watering can|rake|seed dibber|secateurs|trowel|fishing rod|fly fishing rod|small fishing net|big fishing net|"
			+ "harpoon|lobster pot|light source|lantern|candle lantern|oil lamp|bullseye lantern|.*pickaxe|.*\\baxe|.*hatchet)$");

	/**
	 * True when an item survives the quest it's used for, so several quests can share one:
	 * tools by name, and equipment (its wiki page has a bonuses infobox).
	 */
	static boolean reusable(String item, String itemPage)
	{
		return TOOL.matcher(item).matches() || itemPage.matches("(?is).*\\{\\{\\s*Infobox[ _]Bonuses.*");
	}

	/** One way to make an item, from a {{Recipe}} box on its page. */
	static final class Recipe
	{
		final Map<String, Integer> materials = new LinkedHashMap<>(); // name to quantity; "Coins" for a gp fee
		final Map<String, Integer> skills = new LinkedHashMap<>();    // skill to level needed
		String facility = "";
		String tools = "";
		int makes = 1;                                                // items produced per batch
	}

	/** The recipes on an item's page that produce that item, ignoring ones that need materials we can't price later. */
	static List<Recipe> recipes(String item, String itemPage)
	{
		List<Recipe> out = new ArrayList<>();
		for (Map<String, String> p : templates(itemPage, "Recipe"))
		{
			String output = clean(p.getOrDefault("output1", item));
			if (!output.equalsIgnoreCase(item))
			{
				continue;
			}
			Recipe recipe = new Recipe();
			for (int i = 1; p.containsKey("mat" + i); i++)
			{
				recipe.materials.merge(title(clean(p.get("mat" + i))), lastNumber(p.getOrDefault("mat" + i + "quantity", "1"), 1), Integer::sum);
			}
			for (int i = 1; p.containsKey("skill" + i); i++)
			{
				recipe.skills.put(title(clean(p.get("skill" + i))), lastNumber(p.getOrDefault("skill" + i + "lvl", "1"), 1));
			}
			recipe.facility = clean(p.getOrDefault("facilities", ""));
			recipe.tools = clean(p.getOrDefault("tools", ""));
			recipe.makes = Math.max(1, lastNumber(p.getOrDefault("output1quantity", "1"), 1));
			if (!recipe.materials.isEmpty())
			{
				out.add(recipe);
			}
		}
		return out;
	}

	/** Added to a general page's title to name an item where any type will do: "Nails (any type)". */
	static final String ANY_TYPE = " (any type)";

	/** Metal tiers in order, with the level each needs for tools and arrows. */
	static final String[] METALS = {"Bronze", "Iron", "Steel", "Black", "Mithril", "Adamant", "Rune", "Dragon"};
	static final int[] TOOL_LEVELS = {1, 1, 6, 11, 21, 31, 41, 61};
	static final int[] ARROW_LEVELS = {1, 1, 5, 10, 20, 30, 40, 60};

	/**
	 * The types listed on a general page: links whose last word matches the page's,
	 * e.g. "Bronze nails" and "Steel nails" on "Nails", or "Rune pickaxe" on "Pickaxe".
	 */
	static List<String> variants(String generalTitle, String page)
	{
		if (NOT_A_CATEGORY.matcher(page).find())
		{
			return new ArrayList<>(); // a skill, NPC, place or quest page, not a family of items like "Nails"
		}
		String[] words = generalTitle.toLowerCase().split(" ");
		String stem = words[words.length - 1].replaceAll("s$", "");
		List<String> out = new ArrayList<>();
		Matcher m = ITEM.matcher(page);
		while (m.find() && out.size() < 12)
		{
			String linked = m.group(1) != null ? m.group(1) : m.group(2); // [[Bronze nails]] or {{plink|Bronze nails}}
			if (linked == null)
			{
				continue;
			}
			String name = title(linked.trim());
			String[] nameWords = name.toLowerCase().split(" ");
			boolean sameKind = nameWords.length > 1 && nameWords[nameWords.length - 1].replaceAll("s$", "").equals(stem);
			if (sameKind && !name.equalsIgnoreCase(generalTitle) && !out.contains(name) && !name.contains(":"))
			{
				out.add(name);
			}
		}
		// Types named in plain text or inside table templates, e.g. "bronze nails", "adamantite nails"
		Matcher metal = Pattern.compile("(?i)\\b((?:" + String.join("|", METALS) + ")\\w*) (" + Pattern.quote(stem) + "s?)\\b").matcher(page);
		while (metal.find() && out.size() < 12)
		{
			String name = title(metal.group(1).toLowerCase() + " " + metal.group(2).toLowerCase());
			if (out.stream().noneMatch(name::equalsIgnoreCase))
			{
				out.add(name);
			}
		}
		return out;
	}

	/**
	 * The skill and level needed to use a metal tool or arrow, e.g. {"Mining", 41} for "Rune pickaxe";
	 * null when there's no requirement we know of (nails have none).
	 */
	static Object[] levelToUse(String type)
	{
		String lower = type.toLowerCase();
		String skill = lower.endsWith("pickaxe") ? "Mining" : lower.endsWith(" axe") ? "Woodcutting"
			: lower.endsWith("arrow") || lower.endsWith("arrows") ? "Ranged" : null;
		if (skill == null)
		{
			return null;
		}
		for (int i = 0; i < METALS.length; i++)
		{
			if (lower.startsWith(METALS[i].toLowerCase()))
			{
				return new Object[]{skill, skill.equals("Ranged") ? ARROW_LEVELS[i] : TOOL_LEVELS[i]};
			}
		}
		return null;
	}

	/** "Bolts of cloth" to "Bolt of cloth", "Planks" to "Plank": the plural word is the first one before "of", else the last. */
	static String singular(String name)
	{
		String[] words = name.split(" ");
		int i = name.contains(" of ") ? 0 : words.length - 1;
		if (words[i].length() > 3 && words[i].endsWith("s") && !words[i].endsWith("ss"))
		{
			words[i] = words[i].substring(0, words[i].length() - 1);
		}
		return String.join(" ", words);
	}

	/**
	 * Wikitext per requested title from an action=query&prop=revisions response,
	 * following the wiki's title normalisation and redirects.
	 *
	 * @return requested title to [resolved title, wikitext]; missing pages are left out
	 */
	static Map<String, String[]> pages(JsonObject response, List<String> requested)
	{
		JsonObject query = response.has("query") ? response.getAsJsonObject("query") : new JsonObject();
		Map<String, String> renamed = new HashMap<>();
		for (String key : new String[]{"normalized", "redirects"})
		{
			if (query.has(key))
			{
				for (JsonElement e : query.getAsJsonArray(key))
				{
					renamed.put(e.getAsJsonObject().get("from").getAsString(), e.getAsJsonObject().get("to").getAsString());
				}
			}
		}

		Map<String, String> text = new HashMap<>();
		if (query.has("pages"))
		{
			for (JsonElement e : query.getAsJsonArray("pages"))
			{
				JsonObject page = e.getAsJsonObject();
				if (page.has("revisions"))
				{
					text.put(page.get("title").getAsString(), page.getAsJsonArray("revisions").get(0).getAsJsonObject()
						.getAsJsonObject("slots").getAsJsonObject("main").get("content").getAsString());
				}
			}
		}

		Map<String, String[]> out = new LinkedHashMap<>();
		for (String t : requested)
		{
			String resolved = renamed.getOrDefault(t, t);
			resolved = renamed.getOrDefault(resolved, resolved); // normalised, then redirected
			if (text.containsKey(resolved))
			{
				out.put(t, new String[]{resolved, text.get(resolved)});
			}
		}
		return out;
	}

	/** Strips links, templates, bold/italics and tags down to readable text. */
	static String clean(String wikitext)
	{
		return wikitext
			.replaceAll("\\[\\[[^\\]|]*\\|([^\\]]*)\\]\\]", "$1")
			.replaceAll("\\[\\[([^\\]]*)\\]\\]", "$1")
			.replaceAll("\\{\\{[^}]*\\}\\}", "")
			.replaceAll("<[^>]+>", "")
			.replace("'''", "").replace("''", "")
			.replaceAll("\\s+", " ")
			.trim();
	}

	/** Wiki page title form: underscores to spaces, first letter upper case. */
	static String title(String s)
	{
		String t = s.replace('_', ' ').trim();
		return t.isEmpty() ? t : Character.toUpperCase(t.charAt(0)) + t.substring(1);
	}

	static List<JsonObject> rows(JsonObject response)
	{
		List<JsonObject> out = new ArrayList<>();
		if (response.has("bucket") && response.get("bucket").isJsonArray())
		{
			for (JsonElement e : response.getAsJsonArray("bucket"))
			{
				out.add(e.getAsJsonObject());
			}
		}
		return out;
	}

	/** Field as a string. Bucket can return a single value or a list; take the first. */
	static String str(JsonObject o, String key)
	{
		JsonElement e = o.get(key);
		if (e != null && e.isJsonArray())
		{
			JsonArray a = e.getAsJsonArray();
			e = a.size() > 0 ? a.get(0) : null;
		}
		return e != null && e.isJsonPrimitive() ? e.getAsString() : "";
	}

	/** Parses an embedded JSON string, or returns an empty object if it isn't one. */
	static JsonObject json(String s)
	{
		try
		{
			JsonElement e = new JsonParser().parse(s);
			return e.isJsonObject() ? e.getAsJsonObject() : new JsonObject();
		}
		catch (RuntimeException ex)
		{
			return new JsonObject();
		}
	}
}
