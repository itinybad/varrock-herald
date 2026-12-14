package com.tinybad.varrockherald;

import java.awt.BorderLayout;
import java.awt.CardLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.GridLayout;
import java.awt.Insets;
import java.awt.Rectangle;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextField;
import javax.swing.Scrollable;
import javax.swing.SwingUtilities;
import javax.swing.border.EmptyBorder;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import net.runelite.client.game.ItemManager;
import net.runelite.client.ui.ColorScheme;
import net.runelite.client.ui.FontManager;
import net.runelite.client.ui.PluginPanel;
import net.runelite.client.util.AsyncBufferedImage;

public class VarrockHeraldPanel extends PluginPanel
{
	private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("MM-dd HH:mm", Locale.US);
	private static final String TAB_ARCHIVE = "ARCHIVE";
	private static final String TAB_ITEMS = "ITEMS";

	private final ItemManager itemManager;
	private final HeraldHistoryStore historyStore;
	private final HeraldItemFilterStore filterStore;
	private final VarrockHeraldConfig config;
	private final Consumer<DropTier> testTierCallback;
	private final Runnable testDoubleCallback;
	private final Runnable testWantedCallback;
	private final Consumer<HeraldEdition> replayCallback;
	private final Runnable addWhitelistSearchCallback;
	private final Runnable addBlacklistSearchCallback;

	private final CardLayout cardLayout = new CardLayout();
	private final JPanel tabCards = new JPanel(cardLayout);
	private JButton archiveTabBtn;
	private JButton itemsTabBtn;

	// Archive tab components
	private JPanel previewSection;
	private final JLabel statsLabel = new JLabel("Editions: 0  |  0 GP");
	private final JComboBox<String> filterBox = new JComboBox<>(new String[]{
		"All Editions", "Mythic", "Pet / Rare", "Legendary", "Epic", "Rare", "Double Only"
	});
	private final JPanel listContainer = new ViewportWidthPanel();

	// Items tab components
	private final JLabel searchStatusLabel = new JLabel(" ");
	private final JPanel itemsListContainer = new ViewportWidthPanel();
	private final JTextField builtinSearchField = new JTextField();

	private static final class ViewportWidthPanel extends JPanel implements Scrollable
	{
		@Override
		public Dimension getPreferredScrollableViewportSize()
		{
			return getPreferredSize();
		}

		@Override
		public int getScrollableUnitIncrement(Rectangle visibleRect, int orientation, int direction)
		{
			return 16;
		}

		@Override
		public int getScrollableBlockIncrement(Rectangle visibleRect, int orientation, int direction)
		{
			return 64;
		}

		@Override
		public boolean getScrollableTracksViewportWidth()
		{
			return true;
		}

		@Override
		public boolean getScrollableTracksViewportHeight()
		{
			return false;
		}
	}

	public VarrockHeraldPanel(
		ItemManager itemManager,
		HeraldHistoryStore historyStore,
		HeraldItemFilterStore filterStore,
		VarrockHeraldConfig config,
		Consumer<DropTier> testTierCallback,
		Runnable testDoubleCallback,
		Runnable testWantedCallback,
		Consumer<HeraldEdition> replayCallback,
		Runnable addWhitelistSearchCallback,
		Runnable addBlacklistSearchCallback
	)
	{
		super(false);
		this.itemManager = itemManager;
		this.historyStore = historyStore;
		this.filterStore = filterStore;
		this.config = config;
		this.testTierCallback = testTierCallback;
		this.testDoubleCallback = testDoubleCallback;
		this.testWantedCallback = testWantedCallback;
		this.replayCallback = replayCallback;
		this.addWhitelistSearchCallback = addWhitelistSearchCallback;
		this.addBlacklistSearchCallback = addBlacklistSearchCallback;

		setLayout(new BorderLayout(0, 6));
		setBackground(ColorScheme.DARK_GRAY_COLOR);
		setBorder(new EmptyBorder(8, 8, 8, 8));

		add(buildHeaderAndTabs(), BorderLayout.NORTH);

		tabCards.setOpaque(false);
		tabCards.add(buildArchiveTab(), TAB_ARCHIVE);
		tabCards.add(buildItemsTab(), TAB_ITEMS);
		add(tabCards, BorderLayout.CENTER);

		selectTab(TAB_ARCHIVE);
	}

	private JPanel buildHeaderAndTabs()
	{
		JPanel head = new JPanel();
		head.setLayout(new BoxLayout(head, BoxLayout.Y_AXIS));
		head.setOpaque(false);

		JLabel title = new JLabel("The Varrock Herald");
		title.setFont(FontManager.getRunescapeBoldFont().deriveFont(16f));
		title.setForeground(new Color(0xFE, 0xF0, 0x8A));
		title.setAlignmentX(LEFT_ALIGNMENT);
		head.add(title);

		JLabel sub = new JLabel("Front-Page Archives & Item Filters");
		sub.setFont(FontManager.getRunescapeSmallFont());
		sub.setForeground(ColorScheme.LIGHT_GRAY_COLOR);
		sub.setAlignmentX(LEFT_ALIGNMENT);
		head.add(sub);
		head.add(Box.createVerticalStrut(6));

		JPanel tabBar = new JPanel(new GridLayout(1, 2, 4, 0));
		tabBar.setOpaque(false);
		tabBar.setAlignmentX(LEFT_ALIGNMENT);
		tabBar.setMaximumSize(new Dimension(Integer.MAX_VALUE, 26));

		archiveTabBtn = new JButton("Archive");
		itemsTabBtn = new JButton("Items & Filters");
		styleTabButton(archiveTabBtn);
		styleTabButton(itemsTabBtn);
		archiveTabBtn.addActionListener(e -> selectTab(TAB_ARCHIVE));
		itemsTabBtn.addActionListener(e ->
		{
			selectTab(TAB_ITEMS);
			rebuildItemsTab();
		});
		tabBar.add(archiveTabBtn);
		tabBar.add(itemsTabBtn);
		head.add(tabBar);

		return head;
	}

	private void styleTabButton(JButton btn)
	{
		btn.setFont(FontManager.getRunescapeSmallFont());
		btn.setFocusable(false);
		btn.setBorder(new EmptyBorder(4, 6, 4, 6));
	}

	private void selectTab(String tab)
	{
		cardLayout.show(tabCards, tab);
		boolean isArchive = TAB_ARCHIVE.equals(tab);
		archiveTabBtn.setBackground(isArchive ? new Color(0x92, 0x40, 0x0E) : ColorScheme.DARKER_GRAY_COLOR);
		archiveTabBtn.setForeground(isArchive ? new Color(0xFE, 0xF3, 0xC7) : ColorScheme.LIGHT_GRAY_COLOR);
		itemsTabBtn.setBackground(!isArchive ? new Color(0x92, 0x40, 0x0E) : ColorScheme.DARKER_GRAY_COLOR);
		itemsTabBtn.setForeground(!isArchive ? new Color(0xFE, 0xF3, 0xC7) : ColorScheme.LIGHT_GRAY_COLOR);
	}

	public void showSearchHint(String msg, Color color)
	{
		SwingUtilities.invokeLater(() ->
		{
			searchStatusLabel.setText(msg);
			searchStatusLabel.setForeground(color);
		});
	}

	// ========================
	// TAB 1: ARCHIVE & PREVIEW
	// ========================

	private JPanel buildArchiveTab()
	{
		JPanel root = new JPanel(new BorderLayout(0, 6));
		root.setOpaque(false);

		JPanel top = new JPanel();
		top.setLayout(new BoxLayout(top, BoxLayout.Y_AXIS));
		top.setOpaque(false);

		previewSection = new JPanel();
		previewSection.setLayout(new BoxLayout(previewSection, BoxLayout.Y_AXIS));
		previewSection.setOpaque(false);
		previewSection.setAlignmentX(LEFT_ALIGNMENT);

		JPanel previewCard = new JPanel(new BorderLayout(0, 4));
		previewCard.setBackground(ColorScheme.DARKER_GRAY_COLOR);
		previewCard.setBorder(new EmptyBorder(6, 6, 6, 6));
		previewCard.setAlignmentX(LEFT_ALIGNMENT);

		JLabel previewTitle = new JLabel("Live Preview (No Boss Needed)");
		previewTitle.setFont(FontManager.getRunescapeSmallFont());
		previewTitle.setForeground(ColorScheme.LIGHT_GRAY_COLOR);
		previewCard.add(previewTitle, BorderLayout.NORTH);

		JPanel btnGrid = new JPanel(new GridLayout(3, 2, 4, 4));
		btnGrid.setOpaque(false);
		btnGrid.add(makeActionButton("Rare 100k+", new Color(0x1D, 0x4E, 0xD8), () -> testTierCallback.accept(DropTier.RARE)));
		btnGrid.add(makeActionButton("Epic 1M+", new Color(0x6D, 0x28, 0xD9), () -> testTierCallback.accept(DropTier.EPIC)));
		btnGrid.add(makeActionButton("Legend 10M+", new Color(0xB4, 0x53, 0x09), () -> testTierCallback.accept(DropTier.LEGENDARY)));
		btnGrid.add(makeActionButton("Mythic 100M+", new Color(0xBE, 0x12, 0x3C), () -> testTierCallback.accept(DropTier.MYTHIC)));
		btnGrid.add(makeActionButton("Pet / Rare", new Color(0x04, 0x78, 0x57), () -> testTierCallback.accept(DropTier.PET_UNTRADEABLE)));
		btnGrid.add(makeActionButton("Double!", new Color(0xD9, 0x77, 0x06), testDoubleCallback));
		previewCard.add(btnGrid, BorderLayout.CENTER);
		previewCard.add(makeActionButton("Wildy Wanted Poster", new Color(0x7F, 0x1D, 0x1D), testWantedCallback), BorderLayout.SOUTH);
		previewSection.add(previewCard);
		previewSection.add(Box.createVerticalStrut(6));
		previewSection.setVisible(config.enablePreviewMode());
		top.add(previewSection);

		JPanel statsRow = new JPanel(new BorderLayout(4, 0));
		statsRow.setOpaque(false);
		statsRow.setAlignmentX(LEFT_ALIGNMENT);
		statsLabel.setFont(FontManager.getRunescapeSmallFont());
		statsLabel.setForeground(new Color(0xFB, 0xBF, 0x24));
		statsRow.add(statsLabel, BorderLayout.WEST);

		JButton clearBtn = new JButton("Clear");
		clearBtn.setFont(FontManager.getRunescapeSmallFont());
		clearBtn.setFocusable(false);
		clearBtn.setMargin(new Insets(2, 6, 2, 6));
		clearBtn.addActionListener(e ->
		{
			if (historyStore.getEditions().isEmpty())
			{
				return;
			}
			int choice = JOptionPane.showConfirmDialog(
				this,
				"Clear all archived Varrock Herald editions for this account?",
				"Clear Archive",
				JOptionPane.YES_NO_OPTION,
				JOptionPane.WARNING_MESSAGE
			);
			if (choice == JOptionPane.YES_OPTION)
			{
				historyStore.clear();
				rebuild();
			}
		});
		statsRow.add(clearBtn, BorderLayout.EAST);
		top.add(statsRow);
		top.add(Box.createVerticalStrut(4));

		filterBox.setAlignmentX(LEFT_ALIGNMENT);
		filterBox.setMaximumSize(new Dimension(Integer.MAX_VALUE, 26));
		filterBox.addActionListener(e -> rebuild());
		top.add(filterBox);

		root.add(top, BorderLayout.NORTH);

		listContainer.setLayout(new BoxLayout(listContainer, BoxLayout.Y_AXIS));
		listContainer.setBackground(ColorScheme.DARK_GRAY_COLOR);
		JScrollPane scroll = new JScrollPane(listContainer);
		scroll.setBorder(BorderFactory.createEmptyBorder());
		scroll.setHorizontalScrollBarPolicy(JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
		scroll.getVerticalScrollBar().setUnitIncrement(16);
		root.add(scroll, BorderLayout.CENTER);

		return root;
	}

	// ========================
	// TAB 2: VISUAL ITEM SEARCH & UNTRADEABLE MANAGER
	// ========================

	private JPanel buildItemsTab()
	{
		JPanel root = new JPanel(new BorderLayout(0, 6));
		root.setOpaque(false);

		JPanel top = new JPanel();
		top.setLayout(new BoxLayout(top, BoxLayout.Y_AXIS));
		top.setOpaque(false);

		JPanel searchCard = new JPanel(new BorderLayout(0, 4));
		searchCard.setBackground(ColorScheme.DARKER_GRAY_COLOR);
		searchCard.setBorder(new EmptyBorder(6, 6, 6, 6));
		searchCard.setAlignmentX(LEFT_ALIGNMENT);

		JLabel searchTitle = new JLabel("Search Any Item In-Game");
		searchTitle.setFont(FontManager.getRunescapeSmallFont());
		searchTitle.setForeground(ColorScheme.LIGHT_GRAY_COLOR);
		searchCard.add(searchTitle, BorderLayout.NORTH);

		JPanel addBtns = new JPanel(new GridLayout(1, 2, 5, 0));
		addBtns.setOpaque(false);
		addBtns.add(makeActionButton("+ Whitelist", new Color(0x04, 0x78, 0x57), addWhitelistSearchCallback));
		addBtns.add(makeActionButton("+ Blacklist", new Color(0x9F, 0x12, 0x39), addBlacklistSearchCallback));
		searchCard.add(addBtns, BorderLayout.CENTER);

		searchStatusLabel.setFont(FontManager.getRunescapeSmallFont());
		searchStatusLabel.setForeground(new Color(0x93, 0xC5, 0xFD));
		searchStatusLabel.setText("Click a button, then search in the game chatbox.");
		searchCard.add(searchStatusLabel, BorderLayout.SOUTH);

		top.add(searchCard);
		top.add(Box.createVerticalStrut(6));

		JPanel filterRow = new JPanel(new BorderLayout(4, 0));
		filterRow.setOpaque(false);
		filterRow.setAlignmentX(LEFT_ALIGNMENT);
		filterRow.setMaximumSize(new Dimension(Integer.MAX_VALUE, 26));
		JLabel fl = new JLabel("Filter:");
		fl.setFont(FontManager.getRunescapeSmallFont());
		fl.setForeground(ColorScheme.LIGHT_GRAY_COLOR);
		filterRow.add(fl, BorderLayout.WEST);

		builtinSearchField.setToolTipText("Filter built-in untradeables & custom items");
		builtinSearchField.getDocument().addDocumentListener(new DocumentListener()
		{
			@Override
			public void insertUpdate(DocumentEvent e)
			{
				rebuildItemsTab();
			}

			@Override
			public void removeUpdate(DocumentEvent e)
			{
				rebuildItemsTab();
			}

			@Override
			public void changedUpdate(DocumentEvent e)
			{
				rebuildItemsTab();
			}
		});
		filterRow.add(builtinSearchField, BorderLayout.CENTER);
		top.add(filterRow);

		root.add(top, BorderLayout.NORTH);

		itemsListContainer.setLayout(new BoxLayout(itemsListContainer, BoxLayout.Y_AXIS));
		itemsListContainer.setBackground(ColorScheme.DARK_GRAY_COLOR);
		JScrollPane scroll = new JScrollPane(itemsListContainer);
		scroll.setBorder(BorderFactory.createEmptyBorder());
		scroll.setHorizontalScrollBarPolicy(JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
		scroll.getVerticalScrollBar().setUnitIncrement(16);
		root.add(scroll, BorderLayout.CENTER);

		return root;
	}

	public void rebuildItemsTab()
	{
		SwingUtilities.invokeLater(() ->
		{
			itemsListContainer.removeAll();
			String query = builtinSearchField.getText() != null
				? builtinSearchField.getText().trim().toLowerCase(Locale.ROOT)
				: "";

			List<HeraldItemFilterStore.FilterEntry> wl = filterStore.getWhitelistEntries();
			List<HeraldItemFilterStore.FilterEntry> bl = filterStore.getBlacklistEntries();

			// 1. Custom Whitelist Section
			itemsListContainer.add(buildSectionHeader("Whitelist (" + wl.size() + ") — Always Show", new Color(0x34, 0xD3, 0x99)));
			if (wl.isEmpty())
			{
				itemsListContainer.add(buildHintLabel("Empty — click '+ Whitelist' above."));
			}
			else
			{
				for (HeraldItemFilterStore.FilterEntry entry : wl)
				{
					if (!query.isEmpty() && !entry.getDisplayName().toLowerCase(Locale.ROOT).contains(query))
					{
						continue;
					}
					itemsListContainer.add(buildFilterItemRow(entry.getDisplayName(), entry.getItemId(), new Color(0x10, 0xB9, 0x81), "X", () ->
						filterStore.removeWhitelist(entry.getDisplayName())));
					itemsListContainer.add(Box.createVerticalStrut(3));
				}
			}

			itemsListContainer.add(Box.createVerticalStrut(8));

			// 2. Custom Blacklist Section
			itemsListContainer.add(buildSectionHeader("Blacklist (" + bl.size() + ") — Never Show", new Color(0xFB, 0x71, 0x85)));
			if (bl.isEmpty())
			{
				itemsListContainer.add(buildHintLabel("Empty — click '+ Blacklist' or Mute."));
			}
			else
			{
				for (HeraldItemFilterStore.FilterEntry entry : bl)
				{
					if (!query.isEmpty() && !entry.getDisplayName().toLowerCase(Locale.ROOT).contains(query))
					{
						continue;
					}
					itemsListContainer.add(buildFilterItemRow(entry.getDisplayName(), entry.getItemId(), new Color(0xF4, 0x3F, 0x5E), "X", () ->
						filterStore.removeBlacklist(entry.getDisplayName())));
					itemsListContainer.add(Box.createVerticalStrut(3));
				}
			}

			itemsListContainer.add(Box.createVerticalStrut(10));

			// 3. Built-in Rare Untradeables (100% Transparent & Individually Mutable!)
			String builtinTitle = config.enableRareUntradeables()
				? "Built-in Rare Untradeables (Active)"
				: "Built-in Rare Untradeables (Disabled in Settings)";
			itemsListContainer.add(buildSectionHeader(builtinTitle, new Color(0xFD, 0xE0, 0x47)));

			Set<String> parsedBlacklist = filterStore.getParsedBlacklist();
			int matchedBuiltins = 0;
			for (Map.Entry<String, List<String>> group : RareUntradeables.getCuratedGroups().entrySet())
			{
				boolean groupHeaderAdded = false;
				for (String itemName : group.getValue())
				{
					if (!query.isEmpty()
						&& !itemName.toLowerCase(Locale.ROOT).contains(query)
						&& !group.getKey().toLowerCase(Locale.ROOT).contains(query))
					{
						continue;
					}
					if (!groupHeaderAdded)
					{
						itemsListContainer.add(buildSubCategoryHeader(group.getKey()));
						groupHeaderAdded = true;
					}
					boolean muted = filterStore.isBlacklistedName(itemName, parsedBlacklist);
					int cachedId = filterStore.getCachedItemId(itemName);
					itemsListContainer.add(buildBuiltinToggleRow(itemName, cachedId, muted));
					itemsListContainer.add(Box.createVerticalStrut(2));
					matchedBuiltins++;
				}
			}
			if (matchedBuiltins == 0)
			{
				itemsListContainer.add(buildHintLabel("No built-in untradeables match '" + query + "'."));
			}

			itemsListContainer.revalidate();
			itemsListContainer.repaint();
		});
	}

	private JLabel buildSectionHeader(String text, Color color)
	{
		JLabel lbl = new JLabel(text);
		lbl.setFont(FontManager.getRunescapeBoldFont().deriveFont(Font.BOLD, 12f));
		lbl.setForeground(color);
		lbl.setBorder(new EmptyBorder(2, 2, 4, 2));
		lbl.setAlignmentX(LEFT_ALIGNMENT);
		return lbl;
	}

	private JLabel buildSubCategoryHeader(String text)
	{
		JLabel lbl = new JLabel("▸ " + text);
		lbl.setFont(FontManager.getRunescapeSmallFont());
		lbl.setForeground(new Color(0xCB, 0xD5, 0xE1));
		lbl.setBorder(new EmptyBorder(5, 2, 2, 2));
		lbl.setAlignmentX(LEFT_ALIGNMENT);
		return lbl;
	}

	private JLabel buildHintLabel(String text)
	{
		JLabel lbl = new JLabel(text);
		lbl.setFont(FontManager.getRunescapeSmallFont());
		lbl.setForeground(ColorScheme.LIGHT_GRAY_COLOR);
		lbl.setBorder(new EmptyBorder(2, 4, 4, 4));
		lbl.setAlignmentX(LEFT_ALIGNMENT);
		return lbl;
	}

	private JPanel buildFilterItemRow(String name, int itemId, Color stripe, String btnText, Runnable onAction)
	{
		JPanel row = new JPanel(new BorderLayout(5, 0));
		row.setBackground(ColorScheme.DARKER_GRAY_COLOR);
		row.setBorder(BorderFactory.createCompoundBorder(
			BorderFactory.createMatteBorder(0, 3, 0, 0, stripe),
			new EmptyBorder(3, 5, 3, 5)
		));
		row.setMaximumSize(new Dimension(Integer.MAX_VALUE, 32));
		row.setAlignmentX(LEFT_ALIGNMENT);

		if (itemId > 0)
		{
			JLabel icon = new JLabel();
			icon.setPreferredSize(new Dimension(26, 24));
			AsyncBufferedImage img = itemManager.getImage(itemId);
			if (img != null)
			{
				img.addTo(icon);
			}
			row.add(icon, BorderLayout.WEST);
		}

		JLabel nameLbl = new JLabel(name);
		nameLbl.setFont(FontManager.getRunescapeSmallFont());
		nameLbl.setForeground(Color.WHITE);
		nameLbl.setMinimumSize(new Dimension(0, 16));
		nameLbl.setToolTipText(name);
		row.add(nameLbl, BorderLayout.CENTER);

		JButton btn = new JButton(btnText);
		btn.setFont(FontManager.getRunescapeSmallFont());
		btn.setForeground(new Color(0xFB, 0x71, 0x85));
		btn.setFocusable(false);
		btn.setMargin(new Insets(1, 5, 1, 5));
		btn.setToolTipText("Remove " + name);
		btn.addActionListener(e -> onAction.run());
		row.add(btn, BorderLayout.EAST);

		return row;
	}

	private JPanel buildBuiltinToggleRow(String name, int itemId, boolean muted)
	{
		JPanel row = new JPanel(new BorderLayout(4, 0));
		row.setBackground(muted ? new Color(0x27, 0x21, 0x21) : ColorScheme.DARKER_GRAY_COLOR);
		row.setBorder(new EmptyBorder(2, 5, 2, 4));
		row.setMaximumSize(new Dimension(Integer.MAX_VALUE, 26));
		row.setAlignmentX(LEFT_ALIGNMENT);

		JLabel nameLbl = new JLabel(muted ? name + " (Muted)" : name);
		nameLbl.setFont(FontManager.getRunescapeSmallFont());
		nameLbl.setForeground(muted ? new Color(0x9C, 0xA3, 0xAF) : new Color(0xE5, 0xE7, 0xEB));
		nameLbl.setMinimumSize(new Dimension(0, 16));
		nameLbl.setToolTipText(name);
		row.add(nameLbl, BorderLayout.CENTER);

		JButton toggleBtn = new JButton(muted ? "Unmute" : "Mute");
		toggleBtn.setFont(FontManager.getRunescapeSmallFont());
		toggleBtn.setFocusable(false);
		toggleBtn.setMargin(new Insets(1, 4, 1, 4));
		toggleBtn.setForeground(muted ? new Color(0x4A, 0xDE, 0x80) : new Color(0xFB, 0x71, 0x85));
		toggleBtn.addActionListener(e ->
		{
			if (muted)
			{
				filterStore.unmuteBlacklistItem(name);
			}
			else
			{
				filterStore.addBlacklist(itemId, name);
			}
		});
		row.add(toggleBtn, BorderLayout.EAST);

		return row;
	}

	private JButton makeActionButton(String text, Color bg, Runnable action)
	{
		JButton btn = new JButton(text);
		btn.setFont(FontManager.getRunescapeSmallFont());
		btn.setForeground(Color.WHITE);
		btn.setBackground(bg);
		btn.setFocusable(false);
		btn.setBorder(new EmptyBorder(4, 4, 4, 4));
		btn.addActionListener(e -> action.run());
		return btn;
	}

	public void updatePreviewVisibility()
	{
		SwingUtilities.invokeLater(() ->
		{
			if (previewSection != null)
			{
				previewSection.setVisible(config.enablePreviewMode());
				previewSection.revalidate();
				previewSection.repaint();
			}
			revalidate();
			repaint();
		});
	}

	public void rebuild()
	{
		rebuildArchiveTab();
		rebuildItemsTab();
	}

	public void rebuildArchiveTab()
	{
		SwingUtilities.invokeLater(() ->
		{
			if (previewSection != null)
			{
				previewSection.setVisible(config.enablePreviewMode());
			}
			List<HeraldEdition> all = historyStore.getEditions();
			statsLabel.setText("Editions: " + all.size() + "  |  " + HeraldEdition.formatGp(historyStore.getTotalFeaturedGp()));

			listContainer.removeAll();
			String selectedFilter = (String) filterBox.getSelectedItem();
			int shown = 0;

			for (HeraldEdition edition : all)
			{
				if (!matchesFilter(edition, selectedFilter))
				{
					continue;
				}
				listContainer.add(buildEditionCard(edition));
				listContainer.add(Box.createVerticalStrut(5));
				shown++;
			}

			if (shown == 0)
			{
				JLabel empty = new JLabel("No front-page clippings yet.");
				empty.setFont(FontManager.getRunescapeSmallFont());
				empty.setForeground(ColorScheme.LIGHT_GRAY_COLOR);
				empty.setBorder(new EmptyBorder(16, 4, 16, 4));
				empty.setAlignmentX(LEFT_ALIGNMENT);
				listContainer.add(empty);
			}

			listContainer.revalidate();
			listContainer.repaint();
		});
	}

	private boolean matchesFilter(HeraldEdition edition, String filter)
	{
		if (filter == null || "All Editions".equals(filter))
		{
			return true;
		}
		if ("Double Only".equals(filter))
		{
			return edition.isDoubleEdition();
		}
		return edition.getPrimaryTier() != null && filter.equals(edition.getPrimaryTier().getDisplayName());
	}

	private JPanel buildEditionCard(HeraldEdition edition)
	{
		JPanel card = new JPanel(new BorderLayout(6, 4));
		card.setBackground(ColorScheme.DARKER_GRAY_COLOR);
		Color stripe = edition.getPrimaryTier() != null ? edition.getPrimaryTier().getGlow() : Color.GRAY;
		card.setBorder(BorderFactory.createCompoundBorder(
			BorderFactory.createMatteBorder(0, 3, 0, 0, stripe),
			new EmptyBorder(6, 6, 6, 6)
		));
		card.setMaximumSize(new Dimension(Integer.MAX_VALUE, 74));
		card.setAlignmentX(LEFT_ALIGNMENT);

		HeraldEdition.FeaturedDrop lead = edition.getDrops().isEmpty() ? null : edition.getDrops().get(0);

		JLabel iconLabel = new JLabel();
		iconLabel.setPreferredSize(new Dimension(36, 32));
		if (lead != null && lead.getItemId() > 0)
		{
			AsyncBufferedImage img = itemManager.getImage(lead.getItemId(), lead.getQuantity(), lead.getQuantity() > 1);
			if (img != null)
			{
				img.addTo(iconLabel);
			}
		}
		card.add(iconLabel, BorderLayout.WEST);

		JPanel info = new JPanel();
		info.setLayout(new BoxLayout(info, BoxLayout.Y_AXIS));
		info.setOpaque(false);

		String itemTitle = lead != null
			? (lead.getQuantity() > 1 ? lead.getQuantity() + "x " : "") + lead.getItemName()
			: "Unknown Drop";
		if (edition.isDoubleEdition())
		{
			HeraldEdition.FeaturedDrop second = edition.getDrops().get(1);
			String secondPrefix = second.getQuantity() > 1 ? second.getQuantity() + "x " : "";
			itemTitle += " + " + secondPrefix + second.getItemName();
		}

		JLabel topLine = new JLabel("#" + edition.getIssueNumber() + " " + itemTitle);
		topLine.setFont(FontManager.getRunescapeBoldFont().deriveFont(Font.BOLD, 12f));
		topLine.setForeground(Color.WHITE);
		topLine.setToolTipText(itemTitle);
		info.add(topLine);

		String valStr = HeraldEdition.formatCombinedDisplay(edition) + (edition.isDoubleEdition() ? " [2x]" : "");
		String badges = (edition.isNewCollectionLog() ? " ★CLOG" : "") + (edition.isWilderness() ? " [WILDY]" : "");
		JLabel midLine = new JLabel(valStr + badges);
		midLine.setFont(FontManager.getRunescapeSmallFont());
		midLine.setForeground(stripe);
		info.add(midLine);

		String kcPart = edition.getKillCount() > 0 ? " KC " + edition.getKillCount() : "";
		String datePart = TIME_FMT.format(Instant.ofEpochMilli(edition.getTimestamp()).atZone(ZoneId.systemDefault()));
		JLabel botLine = new JLabel(edition.getSourceName() + kcPart + " • " + datePart);
		botLine.setFont(FontManager.getRunescapeSmallFont());
		botLine.setForeground(ColorScheme.LIGHT_GRAY_COLOR);
		info.add(botLine);

		card.add(info, BorderLayout.CENTER);

		JPanel right = new JPanel(new FlowLayout(FlowLayout.RIGHT, 0, 8));
		right.setOpaque(false);
		JButton replayBtn = new JButton("Read");
		replayBtn.setFont(FontManager.getRunescapeSmallFont());
		replayBtn.setFocusable(false);
		replayBtn.setMargin(new Insets(2, 6, 2, 6));
		replayBtn.addActionListener(e -> replayCallback.accept(edition));
		right.add(replayBtn);
		card.add(right, BorderLayout.EAST);

		return card;
	}
}
