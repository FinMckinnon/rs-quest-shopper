package com.questshopper;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.Graphics;
import java.awt.Insets;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.event.FocusAdapter;
import java.awt.event.FocusEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import javax.swing.BorderFactory;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JTextField;
import javax.swing.border.Border;
import javax.swing.border.EmptyBorder;
import javax.swing.plaf.basic.BasicButtonUI;
import javax.swing.plaf.basic.BasicScrollBarUI;
import net.runelite.client.ui.ColorScheme;

/** Small flat Swing pieces in RuneLite's sidebar style, and the colours they use. */
final class Widgets
{
	// Colours come from RuneLite's ColorScheme wherever it has a suitable one
	static final Color CARD = ColorScheme.DARKER_GRAY_COLOR;
	static final Color HOVER = ColorScheme.DARKER_GRAY_HOVER_COLOR;
	static final Color BUTTON = ColorScheme.MEDIUM_GRAY_COLOR;
	static final Color TEXT = Color.WHITE;
	static final Color MUTED = ColorScheme.LIGHT_GRAY_COLOR;
	static final Color ACCENT = ColorScheme.BRAND_ORANGE;
	static final Color GOOD = ColorScheme.GRAND_EXCHANGE_PRICE;
	static final Color WARN = ColorScheme.PROGRESS_INPROGRESS_COLOR;
	static final Color BAD = new Color(255, 110, 110);
	static final Color LINK = new Color(120, 180, 255);
	static final Color DONE_GREY = new Color(110, 110, 110);
	static final Color INSET = new Color(22, 22, 22);
	static final float SMALL = 12f;
	static final int NOTE_WIDTH = 150; // wrap width for sentences

	private Widgets()
	{
	}

	/** Left and right on one line; either may be null. */
	static JPanel split(JComponent left, JComponent right)
	{
		JPanel row = new JPanel(new BorderLayout(8, 0))
		{
			@Override
			public Dimension getMaximumSize()
			{
				return new Dimension(Integer.MAX_VALUE, getPreferredSize().height); // full width, never taller than needed
			}
		};
		row.setOpaque(false);
		if (left != null)
		{
			row.add(left, BorderLayout.CENTER);
		}
		if (right != null)
		{
			row.add(right, BorderLayout.EAST);
		}
		return row;
	}

	/** Flat RuneLite-style button. Primary is filled orange for the one main action. */
	static JButton button(String text, String tip, boolean primary)
	{
		Color bg = primary ? ACCENT : BUTTON;
		Color hover = primary ? ACCENT.brighter() : ColorScheme.LIGHT_GRAY_COLOR.darker();
		JButton button = new JButton(text);
		button.setUI(new BasicButtonUI());
		button.setToolTipText(tip);
		button.setBackground(bg);
		button.setForeground(primary ? CARD : TEXT);
		button.setFont(button.getFont().deriveFont(Font.BOLD, primary ? 13f : SMALL));
		button.setFocusPainted(false);
		button.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
		Border pad = primary ? new EmptyBorder(8, 12, 8, 12) : new EmptyBorder(4, 10, 4, 10);
		button.setBorder(pad);
		button.addMouseListener(new MouseAdapter()
		{
			@Override
			public void mouseEntered(MouseEvent e)
			{
				if (button.isEnabled())
				{
					button.setBackground(hover);
				}
			}

			@Override
			public void mouseExited(MouseEvent e)
			{
				button.setBackground(bg);
			}
		});
		focusRing(button, pad);
		return button;
	}

	/** Text-only button for secondary actions (Wiki, Clear, Other places). Focusable, unlike a label. */
	static JButton linkButton(String text, String tip)
	{
		JButton button = new JButton(text);
		button.setUI(new BasicButtonUI());
		button.setToolTipText(tip);
		button.setContentAreaFilled(false);
		button.setForeground(LINK);
		button.setFont(button.getFont().deriveFont(SMALL));
		button.setHorizontalAlignment(JButton.LEFT);
		button.setFocusPainted(false);
		button.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
		Border pad = new EmptyBorder(2, 0, 2, 0);
		button.setBorder(pad);
		focusRing(button, pad);
		return button;
	}

	/** Visible keyboard focus: swap the padding for a same-size outline while focused. */
	static void focusRing(JComponent c, Border normal)
	{
		Insets i = normal.getBorderInsets(c);
		Border ring = BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(LINK),
			new EmptyBorder(Math.max(0, i.top - 1), Math.max(0, i.left - 1), Math.max(0, i.bottom - 1), Math.max(0, i.right - 1)));
		c.addFocusListener(new FocusAdapter()
		{
			@Override
			public void focusGained(FocusEvent e)
			{
				c.setBorder(ring);
			}

			@Override
			public void focusLost(FocusEvent e)
			{
				c.setBorder(normal);
			}
		});
	}

	/**
	 * Single line of plain text. Too long for the sidebar? It ends in "..." and the tooltip shows it all,
	 * instead of wrapping mid-phrase.
	 */
	static JLabel line(String text, Color color, float size, boolean bold)
	{
		JLabel label = new JLabel(text);
		label.setForeground(color);
		label.setFont(label.getFont().deriveFont(bold ? Font.BOLD : Font.PLAIN, size));
		label.setToolTipText(text.isEmpty() ? null : text);
		label.setMinimumSize(new Dimension(0, label.getPreferredSize().height)); // lets layouts shrink it to an ellipsis
		return label;
	}

	/** Thin flat scrollbar in the sidebar's colours, without arrow buttons. */
	static class ThinScrollBarUI extends BasicScrollBarUI
	{
		@Override
		protected JButton createDecreaseButton(int orientation)
		{
			return hiddenButton();
		}

		@Override
		protected JButton createIncreaseButton(int orientation)
		{
			return hiddenButton();
		}

		@Override
		protected void paintTrack(Graphics g, JComponent c, Rectangle r)
		{
			g.setColor(CARD);
			g.fillRect(r.x, r.y, r.width, r.height);
		}

		@Override
		protected void paintThumb(Graphics g, JComponent c, Rectangle r)
		{
			if (r.isEmpty())
			{
				return;
			}
			Graphics2D g2 = (Graphics2D) g.create();
			g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
			g2.setColor(isDragging || isThumbRollover() ? MUTED : BUTTON);
			g2.fillRoundRect(r.x + 2, r.y + 2, r.width - 4, r.height - 4, 4, 4);
			g2.dispose();
		}

		private static JButton hiddenButton()
		{
			JButton button = new JButton();
			Dimension none = new Dimension(0, 0);
			button.setPreferredSize(none);
			button.setMinimumSize(none);
			button.setMaximumSize(none);
			return button;
		}
	}

	/** 1px full-width divider line. */
	static JComponent hairline()
	{
		JPanel line = new JPanel();
		line.setBackground(BUTTON);
		line.setPreferredSize(new Dimension(0, 1));
		line.setMaximumSize(new Dimension(Integer.MAX_VALUE, 1));
		return line;
	}

	/** Small text that wraps at word boundaries within the given pixel width. */
	static JLabel wrapped(String text, Color color, int width)
	{
		JLabel label = new JLabel(html(esc(text), width * 3 / 4));
		label.setForeground(color);
		label.setFont(label.getFont().deriveFont(Font.PLAIN, SMALL));
		return label;
	}

	/** A full sentence that wraps at word boundaries. Used only for notices, never for data. */
	static JLabel note(String text, Color color)
	{
		JLabel label = new JLabel(html(esc(text), NOTE_WIDTH));
		label.setForeground(color);
		label.setFont(label.getFont().deriveFont(Font.PLAIN, SMALL));
		label.setBorder(new EmptyBorder(4, 0, 4, 0));
		return label;
	}

	/** Vertical stack whose children all line up on the left (BoxLayout staggers mixed alignments). */
	static JPanel column()
	{
		JPanel stack = new JPanel()
		{
			@Override
			public Component add(Component child)
			{
				if (child instanceof JComponent)
				{
					((JComponent) child).setAlignmentX(LEFT_ALIGNMENT);
				}
				return super.add(child);
			}
		};
		stack.setLayout(new BoxLayout(stack, BoxLayout.Y_AXIS));
		stack.setOpaque(false);
		return stack;
	}

	/** Flat search box with visible placeholder text while empty. */
	static class SearchField extends JTextField
	{
		private final String placeholder;

		SearchField(String placeholder)
		{
			this.placeholder = placeholder;
			setBackground(CARD);
			setForeground(TEXT);
			setCaretColor(TEXT);
			setFont(getFont().deriveFont(13f));
			setBorder(new EmptyBorder(7, 8, 7, 8));
		}

		@Override
		protected void paintComponent(Graphics g)
		{
			super.paintComponent(g);
			if (getText().isEmpty())
			{
				Graphics2D g2 = (Graphics2D) g.create();
				g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
				g2.setColor(MUTED);
				g2.setFont(getFont());
				Insets in = getInsets();
				g2.drawString(placeholder, in.left, in.top + g2.getFontMetrics().getAscent());
				g2.dispose();
			}
		}
	}

	/** Wiki text is data, not markup. */
	static String esc(String text)
	{
		return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
	}

	/** HTML that wraps at the given width; 0 means no fixed width (tooltips). */
	static String html(String text, int width)
	{
		if (text.isEmpty())
		{
			return "";
		}
		return width == 0 ? "<html>" + text + "</html>" : "<html><body style='width:" + width + "px'>" + text + "</body></html>";
	}
}
