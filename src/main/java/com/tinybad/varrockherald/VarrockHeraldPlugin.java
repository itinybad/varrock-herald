package com.tinybad.varrockherald;

import com.google.gson.Gson;
import com.google.inject.Provides;
import java.awt.Color;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.inject.Inject;
import lombok.extern.slf4j.Slf4j;
import net.runelite.api.ChatMessageType;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.api.Hitsplat;
import net.runelite.api.HitsplatID;
import net.runelite.api.ItemComposition;
import net.runelite.api.Player;
import net.runelite.api.events.BeforeRender;
import net.runelite.api.events.ChatMessage;
import net.runelite.api.events.CommandExecuted;
import net.runelite.api.events.GameTick;
import net.runelite.api.events.HitsplatApplied;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.gameval.VarClientID;
import net.runelite.api.gameval.VarbitID;
import net.runelite.api.widgets.Widget;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.chat.ChatMessageManager;
import net.runelite.client.chat.QueuedMessage;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.eventbus.Subscribe;
import net.runelite.client.events.ConfigChanged;
import net.runelite.client.events.NpcLootReceived;
import net.runelite.client.events.ProfileChanged;
import net.runelite.client.events.RuneScapeProfileChanged;
import net.runelite.client.events.ServerNpcLoot;
import net.runelite.client.game.ItemManager;
import net.runelite.client.game.ItemStack;
import net.runelite.client.game.chatbox.ChatboxItemSearch;
import net.runelite.client.plugins.Plugin;
import net.runelite.client.plugins.PluginDescriptor;
import net.runelite.client.plugins.loottracker.LootReceived;
import net.runelite.client.ui.ClientToolbar;
import net.runelite.client.ui.NavigationButton;
import net.runelite.client.ui.overlay.OverlayManager;
import net.runelite.client.util.ImageCapture;
import net.runelite.client.util.ImageUtil;
import net.runelite.client.util.Text;
import net.runelite.http.api.item.ItemPrice;

@Slf4j
@PluginDescriptor(
	name = "The Varrock Herald",
	internalName = "varrock-herald",
	description = "Front-page Varrock Herald newspaper celebrations for high-value drops, pets, and rare untradeables.",
	tags = {"loot", "drop", "popup", "celebration", "newspaper", "varrock", "herald", "pet", "untradeable", "collection log"}
)
public class VarrockHeraldPlugin extends Plugin
{
	private static final String COLLECTION_LOG_NOTIFICATION_TITLE = "Collection log";
	private static final String COLLECTION_LOG_NEW_ITEM_PREFIX = "New item:";
	private static final int[] NATIVE_POPUP_PAINT_COMPONENTS = {
		InterfaceID.NotificationDisplay.BACKGROUND,
		InterfaceID.NotificationDisplay.FRAME,
		InterfaceID.NotificationDisplay.TITLE,
		InterfaceID.NotificationDisplay.TITLE_TEXT,
		InterfaceID.NotificationDisplay.MAIN,
		InterfaceID.NotificationDisplay.MAIN_TEXT
	};

	// Chat message regexes for KC, Collection Log & Untradeables (covers Raids, Minigames, Bosses & Clues)
	private static final Pattern KC_PREFIX_PATTERN = Pattern.compile(
		"Your (?:completed|subdued) (.+?) (?:count|score) is:? ([\\d,]+)\\.?",
		Pattern.CASE_INSENSITIVE
	);
	private static final Pattern KC_STANDARD_PATTERN = Pattern.compile(
		"Your (.+?) (?:kill|chest|completion|harvest|lap|success) (?:count|score) is:? ([\\d,]+)\\.?",
		Pattern.CASE_INSENSITIVE
	);
	private static final Pattern KC_GENERIC_PATTERN = Pattern.compile(
		"Your (.+?) count is:? ([\\d,]+)\\.?",
		Pattern.CASE_INSENSITIVE
	);
	private static final Pattern CLUE_KC_PATTERN = Pattern.compile(
		"You have completed ([\\d,]+) (\\w+) Treasure Trails\\.",
		Pattern.CASE_INSENSITIVE
	);
	private static final Pattern GOTR_KC_PATTERN = Pattern.compile(
		"Amount of rifts you have closed:? ([\\d,]+)\\.?",
		Pattern.CASE_INSENSITIVE
	);
	private static final Pattern NEW_CLOG_PATTERN = Pattern.compile(
		"New item added to your collection log: (.+)",
		Pattern.CASE_INSENSITIVE
	);

	private static final String ORIGIN_LOOT_RECEIVED = "LOOT";
	private static final String ORIGIN_NPC_LOOT = "NPC";
	private static final String ORIGIN_SERVER_NPC_LOOT = "SERVER_NPC";
	private static final long BOSS_SOURCE_TTL_MS = 10_000L;
	private static final long SAFE_EXIT_DELAY_MS = 1200L;
	private static final int MAX_DEFERRED_WILDERNESS_EDITIONS = 15;

	// Iconic OSRS Item IDs & cheeky placeholder RSN for one-click live preview buttons
	private static final String PREVIEW_PLAYER_NAME = "Anyone But You";
	private static final int PREVIEW_DRAGON_PLATELEGS = 4087;
	private static final int PREVIEW_ABYSSAL_WHIP = 4151;
	private static final int PREVIEW_BANDOS_CHESTPLATE = 11832;
	private static final int PREVIEW_TWISTED_BOW = 20997;
	private static final int PREVIEW_OLMLET = 20851;

	@Inject
	private Client client;

	@Inject
	private ClientThread clientThread;

	@Inject
	private VarrockHeraldConfig config;

	@Inject
	private ConfigManager configManager;

	@Inject
	private ItemManager itemManager;

	@Inject
	private OverlayManager overlayManager;

	@Inject
	private ClientToolbar clientToolbar;

	@Inject
	private ChatMessageManager chatMessageManager;

	@Inject
	private ImageCapture imageCapture;

	@Inject
	private ScheduledExecutorService executor;

	@Inject
	private Gson gson;

	@Inject
	private HeraldHistoryStore historyStore;

	@Inject
	private HeraldItemFilterStore filterStore;

	@Inject
	private ChatboxItemSearch itemSearch;

	@Inject
	private VarrockHeraldOverlay overlay;

	@Inject
	private HeraldSoundPlayer soundPlayer;

	private volatile VarrockHeraldPanel panel;
	private NavigationButton navButton;

	// Recent KC & CLog correlation caches (owned by ClientThread)
	private final Map<String, Integer> recentKcBySource = new HashMap<>();
	private final Map<String, Long> recentNewClogItems = new HashMap<>();
	private final Map<String, Long> celebratedClogItems = new HashMap<>();
	private final Map<String, DedupEntry> dedupLootKeys = new HashMap<>();
	private final List<HeraldEdition> deferredWildernessEditions = new ArrayList<>();
	private long safeExitDetectedMs = 0L;
	private String lastKnownBossSource = "Gielinor";
	private long lastBossSourceMs = 0L;
	private long lastLootOrKcMs = 0L;
	private volatile String lastEvaluatedClogMain = null;
	private boolean lastEvaluatedClogShouldHide = false;
	private boolean nativePopupHiddenByUs = false;
	private volatile boolean running = false;

	// 350ms batch buffer so simultaneous drops (e.g. Tbow + Olmlet or Barrows double chest) become a Double Edition!
	private final List<PendingDrop> pendingBatch = new ArrayList<>();
	private ScheduledFuture<?> batchFlushFuture;
	private boolean pendingPetChat = false;
	private String pendingPetChatSource = null;

	@Provides
	VarrockHeraldConfig provideConfig(ConfigManager configManager)
	{
		return configManager.getConfig(VarrockHeraldConfig.class);
	}

	@Override
	protected void startUp()
	{
		running = true;
		try
		{
			soundPlayer.setCustomSoundsDir(getPluginDirectory().joinSegment("sounds"));
		}
		catch (Exception ex)
		{
			log.debug("Failed to resolve Varrock Herald plugin data directory", ex);
			soundPlayer.setCustomSoundsDir(null);
		}
		DropRates.ensureLoaded(gson);
		historyStore.load();
		filterStore.loadIconCache();

		overlay.setScreenshotCallback(this::handlePeakScreenshot);
		overlayManager.add(overlay);

		panel = new VarrockHeraldPanel(
			itemManager,
			historyStore,
			filterStore,
			config,
			this::triggerPreviewTier,
			this::triggerPreviewDouble,
			this::replayEdition,
			() -> openInGameItemSearch(true),
			() -> openInGameItemSearch(false)
		);
		panel.rebuild();

		BufferedImage icon = ImageUtil.loadImageResource(VarrockHeraldPlugin.class, "panel_icon.png");
		navButton = NavigationButton.builder()
			.tooltip("The Varrock Herald")
			.icon(icon)
			.priority(6)
			.panel(panel)
			.build();
		clientToolbar.addNavigation(navButton);
	}

	@Override
	protected void shutDown()
	{
		running = false;
		soundPlayer.setCustomSoundsDir(null);
		cancelPendingBatch();
		overlay.setScreenshotCallback(null);
		overlayManager.remove(overlay);
		overlay.clearAll();
		if (navButton != null)
		{
			clientToolbar.removeNavigation(navButton);
			navButton = null;
		}
		panel = null;
		lastEvaluatedClogMain = null;
		clientThread.invokeLater(() ->
		{
			restoreNativePopupIfHidden();
			if (!running)
			{
				lastLootOrKcMs = 0L;
				lastBossSourceMs = 0L;
				lastEvaluatedClogShouldHide = false;
				lastKnownBossSource = "Gielinor";
				recentKcBySource.clear();
				recentNewClogItems.clear();
				celebratedClogItems.clear();
				dedupLootKeys.clear();
				deferredWildernessEditions.clear();
				safeExitDetectedMs = 0L;
			}
		});
	}

	@Subscribe
	public void onProfileChanged(ProfileChanged event)
	{
		reloadProfileStores();
	}

	@Subscribe
	public void onRuneScapeProfileChanged(RuneScapeProfileChanged event)
	{
		clientThread.invokeLater(() ->
		{
			deferredWildernessEditions.clear();
			safeExitDetectedMs = 0L;
		});
		reloadProfileStores();
	}

	private void reloadProfileStores()
	{
		historyStore.load();
		filterStore.loadIconCache();
		VarrockHeraldPanel p = panel;
		if (p != null)
		{
			p.rebuild();
		}
	}

	@Subscribe
	public void onConfigChanged(ConfigChanged event)
	{
		if (!VarrockHeraldConfig.GROUP.equals(event.getGroup()))
		{
			return;
		}
		lastEvaluatedClogMain = null;
		VarrockHeraldPanel p = panel;
		if (p == null)
		{
			return;
		}
		String key = event.getKey();
		if ("enablePreviewMode".equals(key))
		{
			p.updatePreviewVisibility();
		}
		else if ("customWhitelist".equals(key)
			|| "customBlacklist".equals(key)
			|| "enableRareUntradeables".equals(key))
		{
			p.rebuildItemsTab();
		}
	}

	private void openInGameItemSearch(boolean isWhitelist)
	{
		VarrockHeraldPanel initialPanel = panel;
		if (client.getGameState() != GameState.LOGGED_IN)
		{
			if (initialPanel != null)
			{
				initialPanel.showSearchHint("Log in first to search items in the game chatbox.", new Color(0xFB, 0x71, 0x85));
			}
			return;
		}
		String prompt = isWhitelist
			? "Add item to Varrock Herald Whitelist"
			: "Add item to Varrock Herald Blacklist";
		if (initialPanel != null)
		{
			initialPanel.showSearchHint("Search in the game chatbox (Esc to cancel)...", new Color(0xFD, 0xE0, 0x47));
		}
		clientThread.invokeLater(() ->
		{
			if (!running)
			{
				return;
			}
			itemSearch
				.tooltipText(prompt)
				.onItemSelected((rawId) -> clientThread.invokeLater(() ->
				{
					if (!running)
					{
						return;
					}
					int canonId = itemManager.canonicalize(rawId);
					ItemComposition comp = itemManager.getItemComposition(canonId);
					String name = comp != null ? comp.getName() : null;
					if (name == null || name.isBlank() || "null".equalsIgnoreCase(name))
					{
						return;
					}
					VarrockHeraldPanel p = panel;
					if (isWhitelist)
					{
						filterStore.addWhitelist(canonId, name);
						if (p != null)
						{
							p.showSearchHint("Added to Whitelist: " + name, new Color(0x4A, 0xDE, 0x80));
							p.rebuildItemsTab();
						}
					}
					else
					{
						filterStore.addBlacklist(canonId, name);
						if (p != null)
						{
							p.showSearchHint("Added to Blacklist: " + name, new Color(0xFB, 0x71, 0x85));
							p.rebuildItemsTab();
						}
					}
				}))
				.build();
		});
	}

	// ========================
	// LOOT & EVENT DETECTION
	// ========================

	@Subscribe
	public void onLootReceived(LootReceived event)
	{
		if (event.getItems() == null || event.getItems().isEmpty())
		{
			return;
		}
		String source = event.getName() != null ? event.getName() : "Gielinor";
		recordBossSource(source);
		lastLootOrKcMs = System.currentTimeMillis();
		processItemStacks(source, event.getItems(), ORIGIN_LOOT_RECEIVED);
	}

	@Subscribe
	public void onNpcLootReceived(NpcLootReceived event)
	{
		if (event.getItems() == null || event.getItems().isEmpty())
		{
			return;
		}
		String source = event.getNpc() != null && event.getNpc().getName() != null
			? event.getNpc().getName()
			: "Monster";
		recordBossSource(source);
		lastLootOrKcMs = System.currentTimeMillis();
		processItemStacks(source, event.getItems(), ORIGIN_NPC_LOOT);
	}

	@Subscribe
	public void onServerNpcLoot(ServerNpcLoot event)
	{
		if (event.getItems() == null || event.getItems().isEmpty())
		{
			return;
		}
		String source = event.getComposition() != null && event.getComposition().getName() != null
			? event.getComposition().getName()
			: "Monster";
		recordBossSource(source);
		lastLootOrKcMs = System.currentTimeMillis();
		processItemStacks(source, event.getItems(), ORIGIN_SERVER_NPC_LOOT);
	}

	@Subscribe
	public void onChatMessage(ChatMessage event)
	{
		if (event.getType() != ChatMessageType.GAMEMESSAGE
			&& event.getType() != ChatMessageType.SPAM
			&& event.getType() != ChatMessageType.FRIENDSCHATNOTIFICATION)
		{
			return;
		}

		String clean = Text.removeTags(event.getMessage());

		// 1. Track Boss / Raid / Minigame / Clue Kill Count
		if (tryRecordKillCount(clean))
		{
			lastLootOrKcMs = System.currentTimeMillis();
		}
		else
		{
			Matcher clueMatcher = CLUE_KC_PATTERN.matcher(clean);
			if (clueMatcher.find())
			{
				int kc = parseIntSafe(clueMatcher.group(1));
				String clueTier = clueMatcher.group(2).trim();
				if (kc > 0)
				{
					String key = ("clue scroll (" + clueTier + ")").toLowerCase(Locale.ROOT);
					recentKcBySource.put(key, kc);
					recordBossSource("Clue Scroll (" + clueTier + ")");
					lastLootOrKcMs = System.currentTimeMillis();
				}
			}
		}

		// 2. Track New Collection Log unlock
		Matcher clogMatcher = NEW_CLOG_PATTERN.matcher(clean);
		if (clogMatcher.find())
		{
			String itemName = clogMatcher.group(1).trim().toLowerCase(Locale.ROOT);
			recentNewClogItems.put(itemName, System.currentTimeMillis());
			lastEvaluatedClogMain = null;
		}

		// 3. Detect Pet Drop Broadcast (correlated inside 350ms batch to resolve real Pet ID, Whitelist & prevent duplicates!)
		if (RareUntradeables.isPetChatMessage(clean))
		{
			lastEvaluatedClogMain = null;
			stagePendingPetChat(getFreshBossSource("Gielinor"));
		}
	}

	@Subscribe
	public void onBeforeRender(BeforeRender event)
	{
		int stage = client.getVarcIntValue(VarClientID.NOTIFICATION_STAGE);
		if (stage == 0)
		{
			// Notification is idle; ensure any previously hidden static paint widgets are restored once
			restoreNativePopupIfHidden();
			lastEvaluatedClogMain = null;
			return;
		}

		if (!config.suppressNativeClogPopup())
		{
			restoreNativePopupIfHidden();
			return;
		}

		if (isInWilderness())
		{
			VarrockHeraldConfig.WildernessMode mode = config.wildernessMode();
			if (mode == VarrockHeraldConfig.WildernessMode.DELAY_UNTIL_SAFE
				|| mode == VarrockHeraldConfig.WildernessMode.ARCHIVE_ONLY)
			{
				restoreNativePopupIfHidden();
				return;
			}
		}

		String title = client.getVarcStrValue(VarClientID.NOTIFICATION_TITLE);
		if (!COLLECTION_LOG_NOTIFICATION_TITLE.equalsIgnoreCase(title))
		{
			restoreNativePopupIfHidden();
			return;
		}

		String mainText = client.getVarcStrValue(VarClientID.NOTIFICATION_MAIN);
		if (mainText == null || mainText.isBlank())
		{
			restoreNativePopupIfHidden();
			return;
		}

		boolean shouldHide;
		if (mainText.equals(lastEvaluatedClogMain))
		{
			shouldHide = lastEvaluatedClogShouldHide;
		}
		else
		{
			shouldHide = shouldSuppressClogNotification(mainText);
			lastEvaluatedClogMain = mainText;
			lastEvaluatedClogShouldHide = shouldHide;
		}

		if (shouldHide)
		{
			setNativePopupPaintHidden(true);
			nativePopupHiddenByUs = true;
		}
		else
		{
			restoreNativePopupIfHidden();
		}
	}

	@Subscribe
	public void onGameTick(GameTick event)
	{
		// Expire stale dedup & CLog correlation entries
		long now = System.currentTimeMillis();
		dedupLootKeys.entrySet().removeIf(e -> now - e.getValue().timestampMs > 5000L);
		recentNewClogItems.entrySet().removeIf(e -> now - e.getValue() > 10_000L);
		celebratedClogItems.entrySet().removeIf(e -> now - e.getValue() > 12_000L);

		// Deliver held Wilderness editions once the player is safely outside the Wilderness
		if (!deferredWildernessEditions.isEmpty() && client.getGameState() == GameState.LOGGED_IN)
		{
			if (isInWilderness())
			{
				safeExitDetectedMs = 0L;
			}
			else if (safeExitDetectedMs == 0L)
			{
				safeExitDetectedMs = now;
			}
			else if (now - safeExitDetectedMs >= SAFE_EXIT_DELAY_MS)
			{
				List<HeraldEdition> toDeliver = new ArrayList<>(deferredWildernessEditions);
				deferredWildernessEditions.clear();
				safeExitDetectedMs = 0L;
				for (HeraldEdition held : toDeliver)
				{
					overlay.enqueue(held, false, true, VarrockHeraldOverlay.Placement.TOP_CENTER);
				}
			}
		}
		else
		{
			safeExitDetectedMs = 0L;
		}
	}

	@Subscribe
	public void onHitsplatApplied(HitsplatApplied event)
	{
		if (!config.dismissOnDamage() || !overlay.hasActivePress())
		{
			return;
		}
		Player local = client.getLocalPlayer();
		if (local == null || event.getActor() != local)
		{
			return;
		}
		Hitsplat hitsplat = event.getHitsplat();
		if (hitsplat != null && isDamageHitsplat(hitsplat.getHitsplatType(), hitsplat.getAmount()))
		{
			overlay.dismissAllSmoothly();
		}
	}

	@Subscribe
	public void onCommandExecuted(CommandExecuted event)
	{
		String cmd = event.getCommand().toLowerCase(Locale.ROOT);
		if (!"herald".equals(cmd) || !config.enablePreviewMode())
		{
			return;
		}
		String arg = (event.getArguments() != null && event.getArguments().length > 0)
			? event.getArguments()[0].toLowerCase(Locale.ROOT)
			: "mythic";
		switch (arg)
		{
			case "rare":
				triggerPreviewTier(DropTier.RARE);
				break;
			case "epic":
				triggerPreviewTier(DropTier.EPIC);
				break;
			case "legendary":
			case "leg":
				triggerPreviewTier(DropTier.LEGENDARY);
				break;
			case "pet":
				triggerPreviewTier(DropTier.PET_UNTRADEABLE);
				break;
			case "double":
			case "twin":
				triggerPreviewDouble();
				break;
			default:
				triggerPreviewTier(DropTier.MYTHIC);
				break;
		}
	}

	// ========================
	// EVALUATION & BATCHING
	// ========================

	private void processItemStacks(String source, Collection<ItemStack> stacks, String eventOrigin)
	{
		// Aggregate identical item IDs within the same drop packet
		Map<Integer, Integer> merged = new HashMap<>();
		for (ItemStack s : stacks)
		{
			int canonId = itemManager.canonicalize(s.getId());
			merged.merge(canonId, s.getQuantity(), Integer::sum);
		}

		Set<String> whitelist = RareUntradeables.parseCustomList(config.customWhitelist());
		Set<String> blacklist = RareUntradeables.parseCustomList(config.customBlacklist());

		for (Map.Entry<Integer, Integer> entry : merged.entrySet())
		{
			int itemId = entry.getKey();
			int qty = entry.getValue();

			// Cross-origin dedup between NpcLootReceived, ServerNpcLoot, and LootReceived within 1500ms,
			// without swallowing rapid legitimate same-origin drops (e.g. Impling/Tempoross/Wintertodt spam).
			String dedupKey = itemId + ":" + qty;
			long now = System.currentTimeMillis();
			DedupEntry prev = dedupLootKeys.get(dedupKey);
			if (prev != null && now - prev.timestampMs < 1500L && !eventOrigin.equals(prev.origin))
			{
				continue;
			}
			dedupLootKeys.put(dedupKey, new DedupEntry(eventOrigin, now));

			ItemComposition comp = itemManager.getItemComposition(itemId);
			String itemName = comp != null && comp.getName() != null ? comp.getName() : ("Item #" + itemId);

			if (RareUntradeables.matchesCustomList(itemName, itemId, blacklist))
			{
				continue;
			}

			boolean untradeable = comp != null && !comp.isTradeable();
			long unitGe = itemManager.getItemPrice(itemId);
			long unitPrice = unitGe;
			if (unitPrice <= 0 && config.fallbackToHighAlch() && comp != null)
			{
				unitPrice = comp.getHaPrice();
			}
			long evalValue = config.useStackValue() ? unitPrice * qty : unitPrice;

			boolean isWhitelisted = RareUntradeables.matchesCustomList(itemName, itemId, whitelist);
			boolean isPetItem = RareUntradeables.isKnownPetName(itemName);
			if (isPetItem && !config.enablePets() && !isWhitelisted)
			{
				continue;
			}
			boolean isCuratedRare = !isPetItem
				&& config.enableRareUntradeables()
				&& RareUntradeables.isCuratedRareUntradeable(itemName);

			DropTier tier = isPetItem
				? DropTier.PET_UNTRADEABLE
				: classifyDrop(evalValue, isCuratedRare, isWhitelisted);
			if (tier == null)
			{
				continue;
			}

			boolean isClog = consumeNewClogFlag(itemName);
			HeraldEdition.FeaturedDrop drop = new HeraldEdition.FeaturedDrop(
				itemId,
				itemName,
				qty,
				unitPrice * qty,
				tier,
				untradeable,
				isPetItem,
				isWhitelisted,
				null
			);
			stageDrop(source, drop, isClog);
		}
	}

	private DropTier classifyDrop(long value, boolean isRareUntradeable, boolean isWhitelisted)
	{
		if (config.mythicThreshold() > 0 && value >= config.mythicThreshold())
		{
			return DropTier.MYTHIC;
		}
		if (isRareUntradeable)
		{
			return DropTier.PET_UNTRADEABLE;
		}
		if (config.legendaryThreshold() > 0 && value >= config.legendaryThreshold())
		{
			return DropTier.LEGENDARY;
		}
		if (config.epicThreshold() > 0 && value >= config.epicThreshold())
		{
			return DropTier.EPIC;
		}
		if (config.rareThreshold() > 0 && value >= config.rareThreshold())
		{
			return DropTier.RARE;
		}
		if (isWhitelisted)
		{
			return DropTier.RARE;
		}
		return null;
	}

	private synchronized void stageDrop(String source, HeraldEdition.FeaturedDrop drop, boolean newClog)
	{
		pendingBatch.add(new PendingDrop(source, drop, newClog));
		markCelebratedItem(drop.getItemName());
		scheduleBatchFlush();
	}

	private synchronized void stagePendingPetChat(String source)
	{
		pendingPetChat = true;
		pendingPetChatSource = source;
		scheduleBatchFlush();
	}

	private void scheduleBatchFlush()
	{
		if (batchFlushFuture != null && !batchFlushFuture.isDone())
		{
			batchFlushFuture.cancel(false);
		}
		batchFlushFuture = executor.schedule(this::flushBatch, 350L, TimeUnit.MILLISECONDS);
	}

	private void cancelPendingBatch()
	{
		synchronized (this)
		{
			if (batchFlushFuture != null)
			{
				batchFlushFuture.cancel(false);
				batchFlushFuture = null;
			}
			pendingBatch.clear();
			pendingPetChat = false;
			pendingPetChatSource = null;
		}
	}

	private void flushBatch()
	{
		if (!running)
		{
			return;
		}
		List<PendingDrop> batch;
		boolean hadPetChat;
		String petChatSource;
		synchronized (this)
		{
			batch = new ArrayList<>(pendingBatch);
			pendingBatch.clear();
			hadPetChat = pendingPetChat;
			petChatSource = pendingPetChatSource;
			pendingPetChat = false;
			pendingPetChatSource = null;
		}

		if (batch.isEmpty() && !hadPetChat)
		{
			return;
		}

		// Perform all ClientThread state reads/mutations & publishing safely on the ClientThread
		clientThread.invokeLater(() ->
		{
			if (!running)
			{
				return;
			}

			if (hadPetChat)
			{
				boolean alreadyHasPet = batch.stream().anyMatch(p ->
					p.drop.isPet() || RareUntradeables.isKnownPetName(p.drop.getItemName()));
				if (!alreadyHasPet)
				{
					String fallbackSrc = petChatSource != null && !"Gielinor".equals(petChatSource)
						? petChatSource
						: getFreshBossSource("Gielinor");
					String src = !batch.isEmpty() ? batch.get(0).source : fallbackSrc;
					RareUntradeables.PetInfo petInfo = resolveRecentClogPet();
					if (petInfo != null && RareUntradeables.isSkillingPet(petInfo.getName()))
					{
						src = "Skilling";
					}
					else if (petInfo == null && !"Gielinor".equals(src))
					{
						petInfo = RareUntradeables.resolvePetBySource(src);
					}
					int petId = petInfo != null ? petInfo.getItemId() : PREVIEW_OLMLET;
					String petName = petInfo != null ? petInfo.getName() : "Rare Pet Drop";
					Set<String> blacklist = RareUntradeables.parseCustomList(config.customBlacklist());
					Set<String> whitelist = RareUntradeables.parseCustomList(config.customWhitelist());
					boolean isWhitelisted = RareUntradeables.matchesCustomList(petName, petId, whitelist);
					if ((config.enablePets() || isWhitelisted)
						&& !RareUntradeables.matchesCustomList(petName, petId, blacklist))
					{
						boolean petClog = consumeNewClogFlag(petName);
						HeraldEdition.FeaturedDrop petDrop = new HeraldEdition.FeaturedDrop(
							petId,
							petName,
							1,
							0L,
							DropTier.PET_UNTRADEABLE,
							true,
							true,
							isWhitelisted,
							null
						);
						batch.add(new PendingDrop(src, petDrop, petClog));
					}
				}
			}

			if (batch.isEmpty())
			{
				return;
			}

			batch.sort(Comparator
				.comparingInt((PendingDrop p) -> p.drop.getTier().getIntensity()).reversed()
				.thenComparing(Comparator.comparingLong((PendingDrop p) -> p.drop.getTotalValue()).reversed()));

			String playerName = getLocalPlayerName();
			int accountType = getLocalAccountType();

			// If 2+ drops arrived in the same kill/chest, pair the top 2 into a Double Jackpot Edition!
			if (batch.size() >= 2)
			{
				PendingDrop first = batch.get(0);
				PendingDrop second = batch.get(1);
				boolean anyClog = first.newClog || second.newClog
					|| consumeNewClogFlag(first.drop.getItemName())
					|| consumeNewClogFlag(second.drop.getItemName());
				int kc = resolveKillCount(first.source);
				List<HeraldEdition.FeaturedDrop> pair = List.of(first.drop, second.drop);
				publishRealEdition(playerName, accountType, first.source, kc, anyClog, pair);

				for (int i = 2; i < batch.size(); i++)
				{
					PendingDrop extra = batch.get(i);
					boolean extraClog = extra.newClog || consumeNewClogFlag(extra.drop.getItemName());
					publishRealEdition(playerName, accountType, extra.source, resolveKillCount(extra.source), extraClog, Collections.singletonList(extra.drop));
				}
			}
			else
			{
				PendingDrop only = batch.get(0);
				boolean clog = only.newClog || consumeNewClogFlag(only.drop.getItemName());
				int kc = resolveKillCount(only.source);
				publishRealEdition(playerName, accountType, only.source, kc, clog, Collections.singletonList(only.drop));
			}
		});
	}

	private void publishRealEdition(
		String playerName,
		int accountType,
		String source,
		int kc,
		boolean newClog,
		List<HeraldEdition.FeaturedDrop> drops
	)
	{
		int issueNo = historyStore.nextIssueNumber();
		HeraldEdition edition = HeraldEdition.create(issueNo, playerName, accountType, source, kc, newClog, drops);
		attachLocalPortrait(edition);

		for (HeraldEdition.FeaturedDrop d : drops)
		{
			markCelebratedItem(d.getItemName());
		}

		historyStore.record(edition);
		VarrockHeraldPanel p = panel;
		if (p != null)
		{
			p.rebuildArchiveTab();
		}

		boolean wildy = isInWilderness();
		VarrockHeraldConfig.WildernessMode wildyMode = config.wildernessMode();
		String chatSuffix = "";

		if (wildy && wildyMode == VarrockHeraldConfig.WildernessMode.ARCHIVE_ONLY)
		{
			chatSuffix = " [Archived - Wilderness]";
		}
		else if (wildy && wildyMode == VarrockHeraldConfig.WildernessMode.DELAY_UNTIL_SAFE)
		{
			while (deferredWildernessEditions.size() >= MAX_DEFERRED_WILDERNESS_EDITIONS)
			{
				deferredWildernessEditions.remove(0);
			}
			deferredWildernessEditions.add(edition);
			safeExitDetectedMs = 0L;
			chatSuffix = " [Held until safe]";
		}
		else
		{
			VarrockHeraldOverlay.Placement placement = resolveOverlayPlacement(wildy, wildyMode);
			overlay.enqueue(edition, false, true, placement);
		}

		if (config.localChatAnnouncement())
		{
			sendLocalChatAnnouncement(edition, chatSuffix);
		}
	}

	// ========================
	// LIVE PREVIEW & REPLAY (FOR IN-GAME TUNING!)
	// ========================

	public void triggerPreviewTier(DropTier tier)
	{
		if (!config.enablePreviewMode())
		{
			return;
		}
		clientThread.invokeLater(() ->
		{
			if (!running || !config.enablePreviewMode())
			{
				return;
			}
			int accountType = getLocalAccountType();
			HeraldEdition.FeaturedDrop sample = buildPreviewDrop(tier);
			String source = previewSourceFor(tier);
			int kc = previewKcFor(tier);
			int issueNo = historyStore.peekNextIssueNumber();

			HeraldEdition edition = HeraldEdition.create(
				issueNo,
				PREVIEW_PLAYER_NAME,
				accountType,
				source,
				kc,
				tier.getIntensity() >= 3,
				Collections.singletonList(sample)
			);
			attachLocalPortrait(edition);
			overlay.enqueue(edition, true, false, resolveOverlayPlacement(isInWilderness(), config.wildernessMode()));
			if (config.localChatAnnouncement())
			{
				sendLocalChatAnnouncement(edition, "");
			}
		});
	}

	public void triggerPreviewDouble()
	{
		if (!config.enablePreviewMode())
		{
			return;
		}
		clientThread.invokeLater(() ->
		{
			if (!running || !config.enablePreviewMode())
			{
				return;
			}
			int accountType = getLocalAccountType();
			int issueNo = historyStore.peekNextIssueNumber();

			List<HeraldEdition.FeaturedDrop> pair = List.of(
				buildPreviewDrop(DropTier.MYTHIC),
				buildPreviewDrop(DropTier.PET_UNTRADEABLE)
			);
			HeraldEdition edition = HeraldEdition.create(
				issueNo,
				PREVIEW_PLAYER_NAME,
				accountType,
				"Chambers of Xeric",
				142,
				true,
				pair
			);
			attachLocalPortrait(edition);
			overlay.enqueue(edition, true, false, resolveOverlayPlacement(isInWilderness(), config.wildernessMode()));
			if (config.localChatAnnouncement())
			{
				sendLocalChatAnnouncement(edition, "");
			}
		});
	}

	public void replayEdition(HeraldEdition edition)
	{
		if (edition == null || edition.getPrimaryTier() == null || edition.getDrops() == null || edition.getDrops().isEmpty())
		{
			return;
		}
		clientThread.invokeLater(() ->
		{
			if (!running)
			{
				return;
			}
			if (edition.getPortraitSnapshot() == null)
			{
				attachLocalPortrait(edition);
			}
			overlay.enqueue(edition, true, false, resolveOverlayPlacement(isInWilderness(), config.wildernessMode()));
		});
	}

	private PlayerPortraitRenderer.PortraitEmote resolveEmoteForEdition(DropTier tier, boolean isDouble)
	{
		if (isDouble || tier == DropTier.PET_UNTRADEABLE)
		{
			return config.petDoubleEmote();
		}
		switch (tier)
		{
			case MYTHIC:
				return config.mythicEmote();
			case LEGENDARY:
				return config.legendaryEmote();
			case EPIC:
				return config.epicEmote();
			case RARE:
			default:
				return config.rareEmote();
		}
	}

	private void attachLocalPortrait(HeraldEdition edition)
	{
		try
		{
			PlayerPortraitRenderer.PortraitEmote emote = resolveEmoteForEdition(
				edition.getPrimaryTier(),
				edition.isDoubleEdition()
			);
			BufferedImage portrait = PlayerPortraitRenderer.capturePresetPortrait(
				client,
				client.getLocalPlayer(),
				240,
				280,
				emote,
				config.customEmoteId(),
				config.customEmoteFrame()
			);
			edition.setPortraitSnapshot(portrait);
			edition.setPortraitOffsetX(emote.getPortraitOffsetX());
			edition.setPortraitOffsetY(emote.getPortraitOffsetY());
		}
		catch (Exception ex)
		{
			log.debug("Failed to capture live 3D player portrait", ex);
		}
	}

	private HeraldEdition.FeaturedDrop buildPreviewDrop(DropTier tier)
	{
		switch (tier)
		{
			case RARE:
				return new HeraldEdition.FeaturedDrop(PREVIEW_DRAGON_PLATELEGS, "Dragon platelegs", 2, 324_000L, DropTier.RARE, false, false, filterStore.isWhitelistedName("Dragon platelegs"), "1/512");
			case EPIC:
				return new HeraldEdition.FeaturedDrop(PREVIEW_ABYSSAL_WHIP, "Abyssal whip", 1, 1_850_000L, DropTier.EPIC, false, false, filterStore.isWhitelistedName("Abyssal whip"), "1/512");
			case LEGENDARY:
				return new HeraldEdition.FeaturedDrop(PREVIEW_BANDOS_CHESTPLATE, "Bandos chestplate", 1, 29_400_000L, DropTier.LEGENDARY, false, false, filterStore.isWhitelistedName("Bandos chestplate"), "1/381");
			case PET_UNTRADEABLE:
				return new HeraldEdition.FeaturedDrop(PREVIEW_OLMLET, "Olmlet", 1, 0L, DropTier.PET_UNTRADEABLE, true, true, filterStore.isWhitelistedName("Olmlet"), "1/53 purple");
			case MYTHIC:
			default:
				return new HeraldEdition.FeaturedDrop(PREVIEW_TWISTED_BOW, "Twisted bow", 1, 1_680_000_000L, DropTier.MYTHIC, false, false, filterStore.isWhitelistedName("Twisted bow"), "~1/1,035");
		}
	}

	private String previewSourceFor(DropTier tier)
	{
		switch (tier)
		{
			case RARE:
				return "Skeletal Wyvern";
			case EPIC:
				return "Abyssal Demon";
			case LEGENDARY:
				return "General Graardor";
			default:
				return "Chambers of Xeric";
		}
	}

	private int previewKcFor(DropTier tier)
	{
		switch (tier)
		{
			case RARE:
				return 412;
			case EPIC:
				return 1428;
			case LEGENDARY:
				return 387;
			default:
				return 142;
		}
	}

	// ========================
	// SILENT SCREENSHOT, CHAT & HELPERS
	// ========================

	private void handlePeakScreenshot(HeraldEdition edition)
	{
		if (!config.autoScreenshot())
		{
			return;
		}
		DropTier primary = edition.getPrimaryTier();
		DropTier minTier = config.screenshotMinTier();
		if (minTier == DropTier.MYTHIC)
		{
			if (primary != DropTier.MYTHIC)
			{
				return;
			}
		}
		else if (primary.getIntensity() < minTier.getIntensity())
		{
			return;
		}
		String leadName = edition.getDrops().isEmpty() ? "Drop" : edition.getDrops().get(0).getItemName();
		String safeName = ("Herald_" + edition.getIssueNumber() + "_" + leadName)
			.replaceAll("[^a-zA-Z0-9_\\- ]", "")
			.trim();
		try
		{
			imageCapture.takeScreenshot("Varrock Herald", safeName, false, false, false);
		}
		catch (Exception ex)
		{
			log.debug("Failed to take silent Varrock Herald screenshot", ex);
		}
	}

	private void sendLocalChatAnnouncement(HeraldEdition edition, String suffix)
	{
		DropTier tier = edition.getPrimaryTier();
		HeraldEdition.FeaturedDrop lead = edition.getDrops().get(0);
		String qtyPrefix = lead.getQuantity() > 1 ? lead.getQuantity() + " x " : "";
		String itemDesc;
		if (edition.isDoubleEdition())
		{
			HeraldEdition.FeaturedDrop second = edition.getDrops().get(1);
			String secondPrefix = second.getQuantity() > 1 ? second.getQuantity() + " x " : "";
			itemDesc = qtyPrefix + lead.getItemName() + " + " + secondPrefix + second.getItemName();
		}
		else
		{
			itemDesc = qtyPrefix + lead.getItemName();
		}
		String valText = HeraldEdition.formatCombinedDisplay(edition);
		String kcPart = edition.getKillCount() > 0 ? String.format(Locale.US, " (KC %,d)", edition.getKillCount()) : "";
		String clogPart = edition.isNewCollectionLog() ? " [NEW CLOG!]" : "";
		String extraSuffix = (suffix != null && !suffix.isEmpty()) ? suffix : "";

		String msg = "<col=" + tier.getChatHex() + ">[Varrock Herald #" + edition.getIssueNumber() + "]</col> "
			+ "EXTRA! " + edition.getPlayerName() + " received "
			+ "<col=" + tier.getChatHex() + ">" + itemDesc + "</col> (" + valText + ") from "
			+ edition.getSourceName() + kcPart + clogPart + extraSuffix;

		chatMessageManager.queue(QueuedMessage.builder()
			.type(ChatMessageType.CONSOLE)
			.runeLiteFormattedMessage(msg)
			.build());
	}

	private boolean isInWilderness()
	{
		if (client.getGameState() != GameState.LOGGED_IN)
		{
			return false;
		}
		try
		{
			return client.getVarbitValue(VarbitID.INSIDE_WILDERNESS) == 1;
		}
		catch (Exception ignored)
		{
			return false;
		}
	}

	static VarrockHeraldOverlay.Placement resolveOverlayPlacement(
		boolean inWilderness,
		VarrockHeraldConfig.WildernessMode mode
	)
	{
		if (!inWilderness || mode == null)
		{
			return VarrockHeraldOverlay.Placement.TOP_CENTER;
		}
		switch (mode)
		{
			case ABOVE_CHATBOX:
				return VarrockHeraldOverlay.Placement.ABOVE_CHATBOX;
			case OVER_CHATBOX:
				return VarrockHeraldOverlay.Placement.OVER_CHATBOX;
			default:
				return VarrockHeraldOverlay.Placement.TOP_CENTER;
		}
	}

	static boolean isDamageHitsplat(int hitsplatType, int amount)
	{
		if (amount <= 0)
		{
			return false;
		}
		switch (hitsplatType)
		{
			case HitsplatID.HEAL:
			case HitsplatID.SANITY_RESTORE:
			case HitsplatID.BLOCK_ME:
			case HitsplatID.BLOCK_OTHER:
			case HitsplatID.DISEASE_BLOCKED:
				return false;
			default:
				return true;
		}
	}

	private void recordBossSource(String source)
	{
		if (source != null && !source.isBlank())
		{
			lastKnownBossSource = source;
			lastBossSourceMs = System.currentTimeMillis();
		}
	}

	private String getFreshBossSource(String fallback)
	{
		if (lastKnownBossSource != null
			&& !lastKnownBossSource.isBlank()
			&& System.currentTimeMillis() - lastBossSourceMs <= BOSS_SOURCE_TTL_MS)
		{
			return lastKnownBossSource;
		}
		return fallback;
	}

	private boolean tryRecordKillCount(String clean)
	{
		String boss = null;
		int kc = -1;

		Matcher m = KC_PREFIX_PATTERN.matcher(clean);
		if (m.find())
		{
			boss = m.group(1).trim();
			kc = parseIntSafe(m.group(2));
		}
		else
		{
			m = KC_STANDARD_PATTERN.matcher(clean);
			if (m.find())
			{
				boss = m.group(1).trim();
				kc = parseIntSafe(m.group(2));
				if (boss.equalsIgnoreCase("Lunar"))
				{
					boss = "Lunar Chest";
				}
			}
			else
			{
				m = KC_GENERIC_PATTERN.matcher(clean);
				if (m.find())
				{
					boss = m.group(1).trim();
					kc = parseIntSafe(m.group(2));
				}
				else
				{
					m = GOTR_KC_PATTERN.matcher(clean);
					if (m.find())
					{
						boss = "Guardians of the Rift";
						kc = parseIntSafe(m.group(1));
					}
				}
			}
		}

		if (boss != null && !boss.isBlank() && kc > 0)
		{
			String low = boss.toLowerCase(Locale.ROOT);
			recentKcBySource.put(low, kc);
			// Also store normalized raid base names so Challenge/Hard/Expert Mode match base Raid LootReceived names
			if (low.startsWith("chambers of xeric"))
			{
				recentKcBySource.put("chambers of xeric", kc);
			}
			else if (low.startsWith("theatre of blood"))
			{
				recentKcBySource.put("theatre of blood", kc);
			}
			else if (low.startsWith("tombs of amascut"))
			{
				recentKcBySource.put("tombs of amascut", kc);
			}
			else if (low.equals("lunar chest"))
			{
				recentKcBySource.put("moons of peril", kc);
			}
			recordBossSource(boss);
			return true;
		}
		return false;
	}

	private RareUntradeables.PetInfo resolveRecentClogPet()
	{
		long now = System.currentTimeMillis();
		for (Map.Entry<String, Long> e : recentNewClogItems.entrySet())
		{
			if (now - e.getValue() < 6000L)
			{
				RareUntradeables.PetInfo pet = RareUntradeables.resolvePetByName(e.getKey());
				if (pet != null)
				{
					return pet;
				}
			}
		}
		return null;
	}

	private boolean consumeNewClogFlag(String itemName)
	{
		if (itemName == null)
		{
			return false;
		}
		String key = itemName.trim().toLowerCase(Locale.ROOT);
		Long ts = recentNewClogItems.get(key);
		if (ts != null && System.currentTimeMillis() - ts < 6000L)
		{
			recentNewClogItems.remove(key);
			return true;
		}
		return false;
	}

	private void markCelebratedItem(String itemName)
	{
		if (itemName == null || itemName.isBlank())
		{
			return;
		}
		celebratedClogItems.put(itemName.trim().toLowerCase(Locale.ROOT), System.currentTimeMillis());
		lastEvaluatedClogMain = null;
	}

	static String extractClogNotificationItemName(String notificationMainText)
	{
		if (notificationMainText == null || notificationMainText.isBlank())
		{
			return null;
		}
		String stripped = Text.removeTags(notificationMainText).replace('\u00A0', ' ').trim();
		if (!stripped.regionMatches(true, 0, COLLECTION_LOG_NEW_ITEM_PREFIX, 0, COLLECTION_LOG_NEW_ITEM_PREFIX.length()))
		{
			return null;
		}
		String itemName = stripped.substring(COLLECTION_LOG_NEW_ITEM_PREFIX.length()).trim();
		return itemName.isEmpty() ? null : itemName;
	}

	private boolean shouldSuppressClogNotification(String mainText)
	{
		String itemName = extractClogNotificationItemName(mainText);
		if (itemName == null)
		{
			return false;
		}
		String key = itemName.toLowerCase(Locale.ROOT);
		Long celebratedAt = celebratedClogItems.get(key);
		if (celebratedAt != null && System.currentTimeMillis() - celebratedAt < 10_000L)
		{
			return true;
		}
		return willClogItemTriggerHerald(itemName);
	}

	private boolean willClogItemTriggerHerald(String itemName)
	{
		Set<String> blacklist = RareUntradeables.parseCustomList(config.customBlacklist());
		if (RareUntradeables.matchesCustomList(itemName, -1, blacklist))
		{
			return false;
		}
		Set<String> whitelist = RareUntradeables.parseCustomList(config.customWhitelist());

		// Pets always celebrate via chat or loot (including skilling pets with no loot event)
		RareUntradeables.PetInfo pet = RareUntradeables.resolvePetByName(itemName);
		if (pet != null)
		{
			if (RareUntradeables.matchesCustomList(itemName, pet.getItemId(), blacklist))
			{
				return false;
			}
			boolean whitelisted = RareUntradeables.matchesCustomList(itemName, pet.getItemId(), whitelist);
			return config.enablePets() || whitelisted;
		}

		// Non-pet CLogs only trigger Varrock Herald on actual loot/kill events (not shop purchases like MTA/Graceful)
		if (System.currentTimeMillis() - lastLootOrKcMs > 3000L)
		{
			return false;
		}

		int matchedId = -1;
		long evalValue = 0L;
		List<ItemPrice> searchResults = itemManager.search(itemName);
		if (searchResults != null)
		{
			for (ItemPrice result : searchResults)
			{
				if (result != null && result.getName() != null && result.getName().equalsIgnoreCase(itemName))
				{
					int canonId = itemManager.canonicalize(result.getId());
					long price = itemManager.getItemPrice(canonId);
					if (matchedId <= 0 || price > evalValue)
					{
						matchedId = canonId;
						evalValue = price;
					}
				}
			}
		}
		if (matchedId <= 0)
		{
			matchedId = filterStore.getCachedItemId(itemName);
		}
		if (matchedId > 0)
		{
			if (RareUntradeables.matchesCustomList(itemName, matchedId, blacklist))
			{
				return false;
			}
			if (evalValue <= 0 && config.fallbackToHighAlch())
			{
				ItemComposition comp = itemManager.getItemComposition(matchedId);
				if (comp != null)
				{
					evalValue = comp.getHaPrice();
				}
			}
		}

		boolean isWhitelisted = RareUntradeables.matchesCustomList(itemName, matchedId, whitelist);
		boolean isCuratedRare = config.enableRareUntradeables()
			&& RareUntradeables.isCuratedRareUntradeable(itemName);
		return classifyDrop(evalValue, isCuratedRare, isWhitelisted) != null;
	}

	private void restoreNativePopupIfHidden()
	{
		if (!nativePopupHiddenByUs)
		{
			return;
		}
		setNativePopupPaintHidden(false);
		nativePopupHiddenByUs = false;
	}

	private void setNativePopupPaintHidden(boolean hidden)
	{
		for (int componentId : NATIVE_POPUP_PAINT_COMPONENTS)
		{
			Widget widget = client.getWidget(componentId);
			if (widget == null)
			{
				continue;
			}
			widget.setHidden(hidden);
			Widget[] children = widget.getDynamicChildren();
			if (children != null)
			{
				for (Widget child : children)
				{
					if (child != null)
					{
						child.setHidden(hidden);
					}
				}
			}
		}
	}

	private String getLocalPlayerName()
	{
		Player local = client.getLocalPlayer();
		if (local != null && local.getName() != null && !local.getName().isBlank())
		{
			return local.getName();
		}
		return "Adventurer";
	}

	private int getLocalAccountType()
	{
		try
		{
			return client.getVarbitValue(VarbitID.IRONMAN);
		}
		catch (Exception ignored)
		{
			return 0;
		}
	}

	private int resolveKillCount(String source)
	{
		if (source == null || source.isBlank())
		{
			return -1;
		}
		String key = source.trim().toLowerCase(Locale.ROOT);
		int found = lookupKillCountKey(key);
		if (found > 0)
		{
			return found;
		}
		String normalized = DropRates.normalizeSource(source);
		if (!normalized.equals(key))
		{
			return lookupKillCountKey(normalized);
		}
		return -1;
	}

	private int lookupKillCountKey(String key)
	{
		Integer recent = recentKcBySource.get(key);
		if (recent != null && recent > 0)
		{
			return recent;
		}
		// Fallback to RuneLite's built-in ChatCommands killcount storage
		try
		{
			Integer stored = configManager.getRSProfileConfiguration("killcount", key, Integer.class);
			if (stored != null && stored > 0)
			{
				return stored;
			}
		}
		catch (Exception ignored)
		{
		}
		return -1;
	}

	private static int parseIntSafe(String raw)
	{
		try
		{
			return Integer.parseInt(raw.replace(",", "").trim());
		}
		catch (NumberFormatException ex)
		{
			return -1;
		}
	}

	private static final class DedupEntry
	{
		final String origin;
		final long timestampMs;

		DedupEntry(String origin, long timestampMs)
		{
			this.origin = origin;
			this.timestampMs = timestampMs;
		}
	}

	private static final class PendingDrop
	{
		final String source;
		final HeraldEdition.FeaturedDrop drop;
		final boolean newClog;

		PendingDrop(String source, HeraldEdition.FeaturedDrop drop, boolean newClog)
		{
			this.source = source;
			this.drop = drop;
			this.newClog = newClog;
		}
	}
}
