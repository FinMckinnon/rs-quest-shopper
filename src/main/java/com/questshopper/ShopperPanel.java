package com.questshopper;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.event.KeyAdapter;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.border.EmptyBorder;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import net.runelite.client.ui.PluginPanel;

import static com.questshopper.Widgets.*;

/**
 * Sidebar: pick quests at the top, the shopping list underneath. All methods run on the Swing thread.
 *
 * Styled after RuneLite's flat dark panels. Long names and locations show a "more" link instead of
 * wrapping mid-phrase; only full-sentence notices wrap.
 */
class ShopperPanel extends PluginPanel
{
	// Room for text in pixels: the panel, a card, and an "Other places" row beside its Use button
	private static final int PANEL_TEXT = PANEL_WIDTH - 12;
	private static final int CARD_TEXT = PANEL_TEXT - 16;
	private static final int NESTED_TEXT = CARD_TEXT - 76;
	private static final int MAX_OTHERS = 30;
	private static final String DONE = "Already owned";
	private static final String GIVEN = "Given during the quest";

	private final QuestShopperPlugin plugin;
	private final Set<String> picked;
	/** Section titles the player has folded away. The two information-only sections start folded. */
	private final Set<String> collapsed = new HashSet<>(Set.of(DONE, GIVEN));
	/** Items whose "Other places" list is open. */
	private final Set<String> openOthers = new HashSet<>();
	/** Long texts the player has expanded with "more". */
	private final Set<String> expandedText = new HashSet<>();
	private final SearchField search = new SearchField("Search quests");
	private final JPanel questList = column();
	private final JLabel pickedLabel = line("", MUTED, SMALL, false);
	private final JButton clear = linkButton("Clear", "Untick every quest");
	private final JButton build = button("Build shopping list", "Read the picked quests from the OSRS Wiki", true);
	private final JLabel status = note("", MUTED);
	private final JPanel results = column();
	private List<String> quests = new ArrayList<>();
	/** From the latest plan: which type to get for "any type" items. */
	private Map<String, String> typeToGet = new HashMap<>();
	/** From the latest plan: items that are cheaper to make, and how. */
	private Map<String, String> cheaperToMake = new HashMap<>();
	private List<String> completed = new ArrayList<>();

	ShopperPanel(QuestShopperPlugin plugin, Set<String> picked)
	{
		this.plugin = plugin;
		this.picked = picked;

		JLabel title = line("Quest Shopper", TEXT, 16f, true);

		search.setToolTipText("Search quests");
		search.getDocument().addDocumentListener(new DocumentListener()
		{
			@Override
			public void insertUpdate(DocumentEvent e)
			{
				fillQuestList();
			}

			@Override
			public void removeUpdate(DocumentEvent e)
			{
				fillQuestList();
			}

			@Override
			public void changedUpdate(DocumentEvent e)
			{
				fillQuestList();
			}
		});

		questList.setOpaque(true);
		questList.setBackground(CARD);
		JScrollPane questScroll = new JScrollPane(questList);
		questScroll.setBorder(BorderFactory.createMatteBorder(1, 0, 0, 0, BUTTON)); // hairline under the search box
		questScroll.setPreferredSize(new Dimension(0, 200));
		questScroll.getVerticalScrollBar().setUnitIncrement(16);
		questScroll.getVerticalScrollBar().setUI(new ThinScrollBarUI());
		questScroll.getVerticalScrollBar().setPreferredSize(new Dimension(8, 0));

		clear.addActionListener(e ->
		{
			picked.clear();
			fillQuestList();
		});
		JPanel pickedRow = new JPanel(new BorderLayout());
		pickedRow.setOpaque(false);
		pickedRow.add(pickedLabel, BorderLayout.CENTER);
		pickedRow.add(clear, BorderLayout.EAST);

		build.addActionListener(e -> plugin.build(new ArrayList<>(picked)));

		add(title);
		add(note("Pick the quests you're doing to see what you're missing and where to get it.", MUTED));
		add(search);
		add(questScroll);
		add(pickedRow);
		add(build);
		add(status);
		add(results);
		fillQuestList();
	}

	/** Quests to pick from, and finished ones shown greyed out underneath (empty when logged out). */
	void setQuests(List<String> todo, List<String> done)
	{
		quests = todo;
		completed = done;
		// A finished quest can't stay ticked: it's greyed out, so it could never be unticked
		if (picked.removeAll(done))
		{
			plugin.savePicks(new ArrayList<>(picked));
		}
		fillQuestList();
	}

	/** After a quest on the list was finished: build again from what's still ticked, or empty the list. */
	void rebuildWithoutFinished()
	{
		if (!picked.isEmpty())
		{
			plugin.build(new ArrayList<>(picked));
			return;
		}
		plugin.forgetList();
		results.removeAll();
		status("All the quests on your list are finished.");
		results.revalidate();
		results.repaint();
	}

	void status(String text)
	{
		status.setText(html(esc(text), NOTE_WIDTH));
	}

	/** Redraws the shopping list. startArea is where the route begins, or null when unknown. */
	void show(Planner.Plan plan, List<String> skillGaps, List<String> notFound, Map<String, Set<String>> givenInQuests,
		boolean bankSeen, String startArea)
	{
		results.removeAll();
		status("");
		typeToGet = plan.typeToGet;
		cheaperToMake = plan.cheaperToMake;

		JButton refresh = button("Refresh route", "Plan the route again from where you're standing now", false);
		refresh.addActionListener(e -> plugin.refreshRoute());
		int labelRoom = PANEL_TEXT - refresh.getPreferredSize().width - 8;
		results.add(split(startArea == null ? null : expandable("Start: " + startArea, MUTED, SMALL, false, labelRoom), refresh));
		JButton pins = linkButton(plugin.pinsShown() ? "Clear map pins" : "Show map pins",
			plugin.pinsShown() ? "Remove this list's pins from the world map" : "Put this list's pins back on the world map");
		pins.addActionListener(e -> plugin.togglePins());
		results.add(split(null, pins));
		if (plugin.straightLines())
		{
			results.add(note("Distances are straight lines, so walls and rivers are ignored. "
				+ "Install the Shortest Path plugin to route around them.", MUTED));
		}
		if (plugin.blockedCount() > 0)
		{
			JButton unhide = linkButton("Show them again", "Let the list suggest every hidden place again");
			unhide.addActionListener(e -> plugin.unblockAll());
			results.add(split(line(plugin.blockedCount() + " places hidden", MUTED, SMALL, false), unhide));
		}

		if (!bankSeen)
		{
			results.add(note("Open your bank once so items you own are counted.", WARN));
		}
		if (!notFound.isEmpty())
		{
			results.add(note("No item list on the wiki for: " + String.join(", ", notFound), WARN));
		}
		if (!skillGaps.isEmpty())
		{
			List<JComponent> rows = new ArrayList<>();
			skillGaps.forEach(g -> rows.add(expandable(g, BAD, SMALL, false, PANEL_TEXT)));
			results.add(section("Skills to train", rows, rows.size()));
		}
		if (plan.coins != null && plan.coins.missing() > 0)
		{
			results.add(note(String.format("Also bring %,d gp for quest costs.", plan.coins.need), WARN));
		}

		int toGet = plan.ge.lines.size() + plan.nowhere.lines.size();
		int stop = 1;
		for (Planner.Section area : plan.areas)
		{
			toGet += area.lines.size();
			results.add(section(stop++ + ". " + area.title, cards(area.lines, false), area.lines.size()));
		}
		if (!plan.ge.lines.isEmpty())
		{
			List<JComponent> rows = cards(plan.ge.lines, true);
			JPanel total = new JPanel(new BorderLayout());
			total.setOpaque(false);
			total.add(line("Total", TEXT, 13f, true), BorderLayout.WEST);
			total.add(line(String.format("%,d gp", plan.geTotal), GOOD, 13f, true), BorderLayout.EAST);
			rows.add(total);
			results.add(section("Grand Exchange", rows, plan.ge.lines.size()));
		}
		if (!plan.nowhere.lines.isEmpty())
		{
			results.add(section("No known source", cards(plan.nowhere.lines, false), plan.nowhere.lines.size()));
		}
		if (!plan.making.isEmpty())
		{
			List<JComponent> rows = new ArrayList<>();
			plan.making.forEach((item, how) ->
			{
				JButton buy = linkButton("Buy instead", "Put " + item + " back on the list to buy or collect");
				buy.addActionListener(e -> plugin.choose(item, null));
				JPanel row = column();
				row.add(wrapped(how, TEXT, PANEL_TEXT));
				row.add(buy);
				rows.add(row);
			});
			results.add(section("To make", rows, rows.size()));
		}
		if (!givenInQuests.isEmpty())
		{
			List<JComponent> rows = new ArrayList<>();
			givenInQuests.forEach((item, quests) -> rows.add(wrapped(item + " · in " + String.join(", ", quests), MUTED, PANEL_TEXT)));
			results.add(section(GIVEN, rows, rows.size()));
		}
		if (!plan.done.isEmpty())
		{
			// Grouped by quest; an item two quests need is listed under both
			Map<String, List<Planner.Line>> byQuest = new TreeMap<>();
			plan.done.forEach(l -> (l.quests.isEmpty() ? Set.of("Other") : l.quests)
				.forEach(q -> byQuest.computeIfAbsent(q, k -> new ArrayList<>()).add(l)));
			List<JComponent> rows = new ArrayList<>();
			byQuest.forEach((quest, owned) ->
			{
				JLabel heading = line(quest, TEXT, SMALL, true);
				heading.setBorder(new EmptyBorder(rows.isEmpty() ? 0 : 6, 0, 2, 0));
				rows.add(heading);
				owned.forEach(l -> rows.add(expandable(l.need + " × " + l.item, MUTED, SMALL, false, PANEL_TEXT)));
			});
			results.add(section(DONE, rows, plan.done.size()));
		}
		if (toGet == 0)
		{
			results.add(note(plan.done.isEmpty() ? "These quests don't need any items." : "You have everything. Good luck!",
				plan.done.isEmpty() ? MUTED : GOOD));
		}

		revalidate();
		repaint();
	}

	private void fillQuestList()
	{
		questList.removeAll();
		String filter = search.getText().trim().toLowerCase();
		// Picked quests first, then a hairline, then the rest
		List<String> matching = new ArrayList<>();
		quests.stream().filter(q -> filter.isEmpty() || q.toLowerCase().contains(filter)).forEach(matching::add);
		matching.stream().filter(picked::contains).forEach(quest -> questList.add(questRow(quest)));
		if (questList.getComponentCount() > 0 && questList.getComponentCount() < matching.size())
		{
			questList.add(hairline());
		}
		matching.stream().filter(quest -> !picked.contains(quest)).forEach(quest -> questList.add(questRow(quest)));
		if (questList.getComponentCount() == 0)
		{
			JLabel empty = line(quests.isEmpty() ? "Log in to see your quests" : "No quests match", MUTED, SMALL, false);
			empty.setBorder(new EmptyBorder(8, 8, 8, 8));
			questList.add(empty);
		}

		// Finished quests: greyed out, not pickable, under their own heading
		List<String> done = new ArrayList<>();
		completed.stream().filter(quest -> filter.isEmpty() || quest.toLowerCase().contains(filter)).forEach(done::add);
		if (!done.isEmpty())
		{
			JLabel heading = line("Completed (" + done.size() + ")", MUTED, SMALL, true);
			heading.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createMatteBorder(1, 0, 0, 0, BUTTON),
				new EmptyBorder(8, 8, 4, 8)));
			heading.setMaximumSize(new Dimension(Integer.MAX_VALUE, heading.getPreferredSize().height));
			questList.add(heading);
			for (String quest : done)
			{
				JLabel row = line("✓  " + quest, DONE_GREY, SMALL, false);
				row.setBorder(new EmptyBorder(4, 8, 4, 8));
				row.setToolTipText(quest + " (completed)");
				questList.add(row);
			}
		}
		updatePicked();
		questList.revalidate();
		questList.repaint();
	}

	/** A full-width tickable row: click, or Space/Enter when focused, toggles it. */
	private JComponent questRow(String quest)
	{
		JPanel row = new JPanel(new BorderLayout(8, 0));
		row.setBackground(CARD);
		row.setBorder(new EmptyBorder(5, 8, 5, 8));
		row.setFocusable(true);
		row.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
		row.setMaximumSize(new Dimension(Integer.MAX_VALUE, 28));

		JLabel tick = new JLabel();
		tick.setPreferredSize(new Dimension(16, 16));
		tick.setHorizontalAlignment(JLabel.CENTER);
		JLabel name = line(quest, TEXT, SMALL, false);
		row.add(tick, BorderLayout.WEST);
		row.add(name, BorderLayout.CENTER);

		Runnable paint = () ->
		{
			boolean on = picked.contains(quest);
			tick.setText(on ? "✓" : "");
			tick.setForeground(CARD);
			tick.setOpaque(on);
			tick.setBackground(ACCENT);
			tick.setBorder(BorderFactory.createLineBorder(on ? ACCENT : MUTED));
			name.setForeground(on ? TEXT : MUTED);
		};
		paint.run();

		Runnable toggle = () ->
		{
			if (!picked.remove(quest))
			{
				picked.add(quest);
			}
			fillQuestList(); // re-sorts so picked quests sit at the top
		};
		row.addMouseListener(new MouseAdapter()
		{
			@Override
			public void mouseClicked(MouseEvent e)
			{
				row.requestFocusInWindow();
				toggle.run();
			}

			@Override
			public void mouseEntered(MouseEvent e)
			{
				row.setBackground(HOVER);
			}

			@Override
			public void mouseExited(MouseEvent e)
			{
				row.setBackground(CARD);
			}
		});
		row.addKeyListener(new KeyAdapter()
		{
			@Override
			public void keyPressed(KeyEvent e)
			{
				if (e.getKeyCode() == KeyEvent.VK_SPACE || e.getKeyCode() == KeyEvent.VK_ENTER)
				{
					toggle.run();
				}
			}
		});
		focusRing(row, new EmptyBorder(5, 8, 5, 8));
		return row;
	}

	private void updatePicked()
	{
		pickedLabel.setText(picked.isEmpty() ? "No quests selected" : picked.size() + " selected");
		pickedLabel.setToolTipText(picked.isEmpty() ? null : html(esc(String.join("\n", picked)).replace("\n", "<br>"), 0));
		clear.setVisible(!picked.isEmpty());
		build.setEnabled(!picked.isEmpty());
	}

	private List<JComponent> cards(List<Planner.Line> lines, boolean inGe)
	{
		List<JComponent> out = new ArrayList<>();
		lines.forEach(l -> out.add(card(l, inGe)));
		return out;
	}

	/**
	 * One item card:
	 *   2 × Bucket                         4 gp
	 *   Shop · Lumbridge General Store
	 *   2 gp each                     1/2 owned
	 *   › Other places (2)                 (opens one row per source, each with Use)
	 *   For Prince Ali Rescue, Gertrude's Cat
	 *   [Buy on GE] 6 gp                   Wiki
	 */
	private JComponent card(Planner.Line line, boolean inGe)
	{
		JPanel card = column();
		card.setOpaque(true);
		card.setBackground(CARD);
		card.setBorder(new EmptyBorder(8, 8, 8, 8));

		// Top right is what this way of getting it costs: the shop price, "Free" for spawns and drops, or the GE price
		String cost = inGe ? gp(line.price * line.missing()) : line.chosen == null ? null : cost(line.chosen, line.missing());
		JLabel costLabel = cost == null ? null : line(cost, GOOD, 13f, true);
		int nameRoom = CARD_TEXT - (costLabel == null ? 0 : costLabel.getPreferredSize().width + 8);
		card.add(split(expandable(line.missing() + " × " + line.item, TEXT, 13f, true, nameRoom), costLabel));

		String type = typeToGet.get(line.item);
		if (type != null)
		{
			card.add(expandable("Any type works. Cheapest you can use: " + type, MUTED, SMALL, false, CARD_TEXT));
		}

		String owned = line.have + "/" + line.need + " owned";
		JLabel ownedLabel = line(owned, MUTED, SMALL, false);
		if (line.chosen != null)
		{
			card.add(expandable(how(line.chosen), MUTED, SMALL, false, CARD_TEXT));
			if (line.chosen.mayBeLocked())
			{
				card.add(line("⚠ May need a key, quest or guild", WARN, SMALL, false));
			}
			if (!line.chosen.entry.isEmpty())
			{
				card.add(wrapped(line.chosen.entry, line.chosen.mayBeLocked() ? WARN : MUTED, CARD_TEXT));
			}
			card.add(split(line(rate(line.chosen), rateColour(line.chosen), SMALL, false), ownedLabel));
			card.add(placeLinks(line.chosen));
		}
		else
		{
			card.add(split(line(inGe ? "Buy on the GE" : "From the quest, or unlisted", MUTED, SMALL, false), ownedLabel));
		}

		List<Planner.Source> others = new ArrayList<>(line.sources);
		others.remove(line.chosen);
		if (!others.isEmpty())
		{
			card.add(Box.createVerticalStrut(4));
			card.add(otherPlaces(line.item, others));
		}

		JButton wiki = linkButton("Wiki", "Open " + line.item + " on the OSRS Wiki");
		wiki.addActionListener(e -> plugin.openWiki(line.item));
		JComponent links = wiki;
		JComponent ge = null;
		if (!inGe && line.tradeable())
		{
			JButton buy = button("Buy on GE", "Move to the Grand Exchange list at the bottom", false);
			buy.addActionListener(e -> plugin.choose(line.item, Planner.GE));
			JLabel price = line(gp(line.price * line.missing()), MUTED, SMALL, false);
			price.setToolTipText(gp(line.price) + " each on the GE");
			JPanel box = new JPanel(new BorderLayout(6, 0));
			box.setOpaque(false);
			box.add(buy, BorderLayout.WEST);
			box.add(price, BorderLayout.CENTER);
			ge = box;
		}
		JPanel actions = split(null, links);
		if (ge != null)
		{
			actions.add(ge, BorderLayout.WEST); // natural width, not stretched
		}
		card.add(Box.createVerticalStrut(4));
		card.add(wrapped("For " + String.join(", ", line.quests), MUTED, CARD_TEXT)); // a list reads fine wrapped
		card.add(Box.createVerticalStrut(4));
		card.add(actions);

		// Sits under the GE price it's being compared with
		String makeNote = cheaperToMake.get(line.item);
		if (makeNote != null)
		{
			JButton makeInstead = linkButton("Make instead", "Swap " + line.item + " for its materials on the route");
			makeInstead.addActionListener(e -> plugin.choose(line.item, Planner.MAKE));
			card.add(Box.createVerticalStrut(4));
			card.add(wrapped("⚒ " + makeNote, GOOD, CARD_TEXT));
			card.add(makeInstead);
		}
		return card;
	}

	/** "› Other places (n)" that opens to one row per source, each with a Use button. Remembers what's open. */
	private JComponent otherPlaces(String item, List<Planner.Source> others)
	{
		// Inset tray, darker than the card with a grey rule down the left, so alternatives don't read as the chosen place
		JPanel rows = column();
		rows.setOpaque(true);
		rows.setBackground(INSET);
		rows.setBorder(BorderFactory.createCompoundBorder(
			BorderFactory.createMatteBorder(0, 2, 0, 0, BUTTON),
			new EmptyBorder(0, 8, 0, 6)));
		boolean first = true;
		for (Planner.Source source : others.subList(0, Math.min(MAX_OTHERS, others.size())))
		{
			JPanel text = column();
			text.add(expandable(source.area, MUTED, SMALL, true, NESTED_TEXT));
			text.add(expandable(how(source), MUTED, SMALL, false, NESTED_TEXT));
			text.add(line(rate(source), rateColour(source), SMALL, false));
			if (source.mayBeLocked())
			{
				text.add(line("⚠ May be locked", WARN, SMALL, false));
			}
			if (!source.entry.isEmpty())
			{
				text.add(wrapped(source.entry, source.mayBeLocked() ? WARN : MUTED, NESTED_TEXT));
			}
			text.add(placeLinks(source));

			JButton use = button("Use", "Get " + item + " here instead", false);
			use.addActionListener(e -> plugin.choose(item, source.key()));
			JPanel useBox = new JPanel(new BorderLayout());
			useBox.setOpaque(false);
			useBox.add(use, BorderLayout.NORTH); // natural height, top aligned with the area name

			JPanel row = new JPanel(new BorderLayout(8, 0));
			row.setOpaque(false);
			row.setBorder(BorderFactory.createCompoundBorder(
				BorderFactory.createMatteBorder(first ? 0 : 1, 0, 0, 0, CARD),
				new EmptyBorder(6, 0, 6, 0)));
			first = false;
			row.add(text, BorderLayout.CENTER);
			row.add(useBox, BorderLayout.EAST);
			rows.add(row);
		}
		rows.setVisible(openOthers.contains(item));

		JButton toggle = linkButton("", "Show other places to get " + item);
		Runnable label = () -> toggle.setText((rows.isVisible() ? "⌄ " : "› ") + "Other places (" + others.size() + ")");
		label.run();
		toggle.addActionListener(e ->
		{
			rows.setVisible(!rows.isVisible());
			if (rows.isVisible())
			{
				openOthers.add(item);
			}
			else
			{
				openOthers.remove(item);
			}
			label.run();
			revalidate();
		});

		JPanel box = column();
		box.add(toggle);
		box.add(Box.createVerticalStrut(2));
		box.add(rows);
		return box;
	}

	/** Collapsible group: chevron and title on the left, item count on the right. Remembers what's folded. */
	private JComponent section(String title, List<JComponent> rows, int count)
	{
		JPanel body = column();
		for (JComponent r : rows)
		{
			body.add(r);
			body.add(Box.createVerticalStrut(6));
		}
		body.setVisible(!collapsed.contains(title));

		JButton header = linkButton("", (body.isVisible() ? "Hide " : "Show ") + title);
		header.setForeground(TEXT);
		header.setFont(header.getFont().deriveFont(Font.BOLD, 14f));
		Runnable label = () -> header.setText((body.isVisible() ? "⌄  " : "›  ") + title);
		label.run();
		header.addActionListener(e ->
		{
			body.setVisible(!body.isVisible());
			if (body.isVisible())
			{
				collapsed.remove(title);
			}
			else
			{
				collapsed.add(title);
			}
			label.run();
			revalidate();
		});

		JPanel top = split(header, line(String.valueOf(count), MUTED, SMALL, false));
		top.setBorder(BorderFactory.createCompoundBorder(
			BorderFactory.createMatteBorder(1, 0, 0, 0, BUTTON),
			new EmptyBorder(10, 0, 6, 0)));

		JPanel group = column();
		group.add(top);
		group.add(body);
		return group;
	}

	/** "Map · Hide" links for a place, left aligned under its details. */
	private JComponent placeLinks(Planner.Source place)
	{
		JPanel links = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
		links.setOpaque(false);
		if (place.hasPosition())
		{
			links.add(mapLink(place));
			links.add(Box.createHorizontalStrut(12));
		}
		links.add(hideLink(place));
		return links;
	}

	/** "Hide" link: never suggest this place again, for spots that turn out to be locked or awkward. */
	private JButton hideLink(Planner.Source place)
	{
		JButton hide = linkButton("Hide", "Don't suggest " + place.where + " again");
		hide.addActionListener(e -> plugin.block(place));
		return hide;
	}

	/** "Map" link that centres the in-game world map on a place; its pin there shows the stop number. */
	private JButton mapLink(Planner.Source place)
	{
		JButton map = linkButton("Map", "Show " + place.where + " on the world map");
		map.addActionListener(e -> plugin.showOnMap(place));
		return map;
	}

	/** "Shop · Varrock General Store", "Mine · Varrock south-east mine", "Kill · Imp at Lumbridge Swamp". */
	private static String how(Planner.Source source)
	{
		return ("Drop".equals(source.type) ? "Kill" : source.type) + " · " + source.where;
	}

	/** "2 gp each", "3 spots", "6 rocks", "5/128 drop". */
	private static String rate(Planner.Source source)
	{
		if (source.detail.isEmpty())
		{
			return source.isDrop() ? "Drop rate unknown" : "";
		}
		if ("Pick".equals(source.type))
		{
			return source.detail.equalsIgnoreCase("Always") ? "Always there" : source.detail + " chance";
		}
		return source.detail + ("Drop".equals(source.type) ? " drop" : "Shop".equals(source.type) ? " each" : "");
	}

	/** Cost of getting qty this way: "4 gp" at a shop (or tokens etc.), "Free" for everything else. */
	static String cost(Planner.Source source, int qty)
	{
		if (!"Shop".equals(source.type))
		{
			return "Free";
		}
		Matcher match = Pattern.compile("^([\\d,]+)\\s*(.*)$").matcher(source.detail);
		if (!match.find())
		{
			return null;
		}
		long total = Long.parseLong(match.group(1).replace(",", "")) * qty;
		return String.format("%,d %s", total, match.group(2));
	}

	private static String gp(long amount)
	{
		return String.format("%,d gp", amount);
	}

	/** Green for shops, spawns and drops of 1 in 10 or better; amber up to 1 in 50; red beyond. */
	private static Color rateColour(Planner.Source source)
	{
		if (!source.isDrop() || source.odds >= 1 / 10.0)
		{
			return GOOD;
		}
		return source.odds >= 1 / 50.0 ? WARN : BAD;
	}

	/**
	 * Text that fits in the given width, or its start with a "more" link that expands it to the full,
	 * wrapped text (and "less" to fold it back). Expanded texts stay expanded when the list redraws.
	 */
	private JComponent expandable(String text, Color color, float size, boolean bold, int width)
	{
		JLabel label = line(text, color, size, bold);
		FontMetrics metrics = label.getFontMetrics(label.getFont());
		if (metrics.stringWidth(text) <= width)
		{
			return label;
		}

		JButton more = linkButton("more", "Show the full text");
		int room = width - more.getPreferredSize().width - 8;
		String start = text;
		while (start.length() > 1 && metrics.stringWidth(start + "…") > room)
		{
			start = start.substring(0, start.length() - 1);
		}
		String shortened = start.trim() + "…";

		Runnable refresh = () ->
		{
			boolean open = expandedText.contains(text);
			label.setText(open ? html(esc(text), room * 3 / 4) : shortened);
			more.setText(open ? "less" : "more");
		};
		refresh.run();
		more.addActionListener(e ->
		{
			if (!expandedText.remove(text))
			{
				expandedText.add(text);
			}
			refresh.run();
			revalidate();
		});

		JPanel linkBox = new JPanel(new BorderLayout());
		linkBox.setOpaque(false);
		linkBox.add(more, BorderLayout.NORTH);
		return split(label, linkBox);
	}

}
