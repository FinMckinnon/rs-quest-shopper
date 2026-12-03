package com.questshopper;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;
import net.runelite.api.coords.WorldPoint;
import net.runelite.client.ui.ColorScheme;
import net.runelite.client.ui.overlay.worldmap.WorldMapPoint;
import net.runelite.client.ui.overlay.worldmap.WorldMapPointManager;

/** Numbered pins on the world map, one per item, matching the list's numbered stops. */
class MapPins
{
	private static final int SIZE = 18;

	private final WorldMapPointManager worldMap;
	private final List<WorldMapPoint> pins = new ArrayList<>();
	private volatile boolean shown = true;

	MapPins(WorldMapPointManager worldMap)
	{
		this.worldMap = worldMap;
	}

	/** Replaces the pins with one for every item's chosen spot, unless the player hid them. */
	void show(Planner.Plan plan)
	{
		clear();
		if (!shown)
		{
			return;
		}
		int stop = 1;
		for (Planner.Section section : plan.areas)
		{
			BufferedImage image = draw(stop);
			for (Planner.Line line : section.lines)
			{
				Planner.Source at = line.chosen;
				if (at != null && at.hasPosition())
				{
					WorldMapPoint pin = new WorldMapPoint(new WorldPoint(at.x, Planner.surfaceY(at.y), 0), image);
					pin.setTooltip(stop + ". " + line.item + " · " + at.where);
					pins.add(pin);
					worldMap.add(pin);
				}
			}
			stop++;
		}
	}

	void clear()
	{
		pins.forEach(worldMap::remove);
		pins.clear();
	}

	boolean shown()
	{
		return shown;
	}

	/** Hides the pins, or lets them show again from the next {@link #show}. */
	void toggle()
	{
		shown = !shown;
	}

	/** An orange disc with the stop number in it. */
	private static BufferedImage draw(int stop)
	{
		BufferedImage image = new BufferedImage(SIZE, SIZE, BufferedImage.TYPE_INT_ARGB);
		Graphics2D g = image.createGraphics();
		g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
		g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);

		g.setColor(ColorScheme.BRAND_ORANGE);
		g.fillOval(1, 1, SIZE - 2, SIZE - 2);
		g.setColor(Color.BLACK);
		g.setStroke(new BasicStroke(1.5f));
		g.drawOval(1, 1, SIZE - 2, SIZE - 2);

		String label = String.valueOf(stop);
		g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, label.length() > 1 ? 9 : 11));
		FontMetrics metrics = g.getFontMetrics();
		g.drawString(label, (SIZE - metrics.stringWidth(label)) / 2, (SIZE - metrics.getHeight()) / 2 + metrics.getAscent());
		g.dispose();
		return image;
	}
}
