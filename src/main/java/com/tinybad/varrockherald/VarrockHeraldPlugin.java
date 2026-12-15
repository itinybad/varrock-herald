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
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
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
import net.runelite.api.events.GameStateChanged;
import net.runelite.api.events.GameTick;
import net.runelite.api.events.HitsplatApplied;
import net.runelite.api.events.ScriptPreFired;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.gameval.VarPlayerID;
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

@Slf4j
@PluginDescriptor(
	name = "The Varrock Herald",
	internalName = "varrock-herald",
	description = "Front-page Varrock Herald newspaper celebrations for high-value drops, pets, and rare untradeables.",
	tags = {"loot", "drop", "popup", "celebration", "newspaper", "varrock", "herald", "pet", "untradeable", "collection log"}
)
public class VarrockHeraldPlugin extends Plugin
{
	private static final String ORIGIN_LOOT_RECEIVED = "LOOT";
	private static final String ORIGIN_NPC_LOOT = "NPC";
	private static final String ORIGIN_SERVER_NPC_LOOT = "SERVER_NPC";
	private static final long SAFE_EXIT_DELAY_MS = 1200L;
	private static final int MAX_DEFERRED_WILDERNESS_EDITIONS = 15;
	private static final int CLOG_VARP_BASELINE_TICKS = 3;
	private static final int[] CLOG_RECENT_ITEM_VARPS = {
		VarPlayerID.COLLECTION_OVERVIEW_LAST_ITEM0,
		VarPlayerID.COLLECTION_OVERVIEW_LAST_ITEM1,
		VarPlayerID.COLLECTION_OVERVIEW_LAST_ITEM2,
		VarPlayerID.COLLECTION_OVERVIEW_LAST_ITEM3
	};

	// Iconic OSRS Item IDs & cheeky placeholder RSN for one-click live preview buttons
	private static final String PREVIEW_PLAYER_NAME = "Anyone But You";
	private static final int PREVIEW_DRAGON_PLATELEGS = 4087;
	private static final int PREVIEW_ABYSSAL_WHIP = 4151;
	private static final int PREVIEW_BANDOS_CHESTPLATE = 11832;
	private static final int PREVIEW_TWISTED_BOW = 20997;
	private static final int PREVIEW_OLMLET = 20851;
	private static final int PREVIEW_VOIDWAKER_GEM = 27687;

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

	// ClientThread-owned collaborators & session state
	private volatile KillCountTracker killCountTracker;
	private volatile ClogPopupSuppressor clogSuppressor;
	private final Map<String, DedupEntry> dedupLootKeys = new HashMap<>();
	private final Set<String> seenClogUnlocks = new HashSet<>();
	private final List<HeraldEdition> deferredWildernessEditions = new ArrayList<>();
	private long safeExitDetectedMs = 0L;
	private long clogSessionStartMs = 0L;
	private boolean clogVarpBaselineReady = false;
	private int clogVarpStableTicks = 0;
	private int lastClogOverviewItem0 = 0;
	private int lastClogOverviewDate0 = 0;
	private volatile boolean running = false;
	private final AtomicInteger sessionGeneration = new AtomicInteger(0);

	// 350ms batch buffer so simultaneous drops (e.g. Tbow + Olmlet or Barrows double chest) become a Double Edition!
	private final Object batchLock = new Object();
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
		int gen = sessionGeneration.incrementAndGet();
		killCountTracker = new KillCountTracker(configManager);
		clogSuppressor = new ClogPopupSuppressor(client, itemManager, config, filterStore, this::handleNewClogDetected);
		clientThread.invokeLater(() ->
		{
			if (sessionGeneration.get() == gen)
			{
				resetClientThreadSessionState();
			}
		});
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
			this::triggerPreviewWanted,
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
		int gen = sessionGeneration.incrementAndGet();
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
		ClogPopupSuppressor suppressorSnapshot = clogSuppressor;
		clientThread.invokeLater(() ->
		{
			if (suppressorSnapshot != null)
			{
				suppressorSnapshot.restoreNativePopupIfHidden();
			}
			if (sessionGeneration.get() == gen)
			{
				resetClientThreadSessionState();
			}
		});
	}

	private void resetClientThreadSessionState()
	{
		if (killCountTracker != null)
		{
			killCountTracker.reset();
		}
		if (clogSuppressor != null)
		{
			clogSuppressor.reset();
		}
		dedupLootKeys.clear();
		seenClogUnlocks.clear();
		deferredWildernessEditions.clear();
		safeExitDetectedMs = 0L;
		resetClogVarpBaseline();
	}

	private void resetClogVarpBaseline()
	{
		clogVarpBaselineReady = false;
		clogVarpStableTicks = 0;
		lastClogOverviewItem0 = 0;
		lastClogOverviewDate0 = 0;
		clogSessionStartMs = System.currentTimeMillis();
	}

	@Subscribe
	public void onProfileChanged(ProfileChanged event)
	{
		reloadProfileStores();
	}

	@Subscribe
	public void onRuneScapeProfileChanged(RuneScapeProfileChanged event)
	{
		cancelPendingBatch();
		clientThread.invokeLater(this::resetClientThreadSessionState);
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
		ClogPopupSuppressor suppressor = clogSuppressor;
		if (suppressor != null)
		{
			clientThread.invokeLater(suppressor::invalidateCache);
		}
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
						}
					}
					else
					{
						filterStore.addBlacklist(canonId, name);
						if (p != null)
						{
							p.showSearchHint("Added to Blacklist: " + name, new Color(0xFB, 0x71, 0x85));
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
		killCountTracker.recordBossSource(source);
		clogSuppressor.markLootOrKcActivity();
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
		killCountTracker.recordBossSource(source);
		clogSuppressor.markLootOrKcActivity();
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
		killCountTracker.recordBossSource(source);
		clogSuppressor.markLootOrKcActivity();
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
		if (killCountTracker.recordKillCountFromChat(clean))
		{
			clogSuppressor.markLootOrKcActivity();
		}

		// 2. Track New Collection Log unlock
		String newClogItem = KillCountTracker.extractNewClogItemName(clean);
		if (newClogItem != null)
		{
			handleNewClogDetected(newClogItem);
		}

		// 3. Detect Pet Drop Broadcast (correlated inside 350ms batch to resolve real Pet ID, Whitelist & prevent duplicates!)
		if (RareUntradeables.isPetChatMessage(clean))
		{
			clogSuppressor.invalidateCache();
			stagePendingPetChat(killCountTracker.getFreshBossSource("Gielinor"));
		}
	}

	@Subscribe
	public void onGameStateChanged(GameStateChanged event)
	{
		GameState state = event.getGameState();
		// Never reset on GameState.LOADING (chunk boundary / teleport / raid room transition keeps VarPs intact)
		if (state != GameState.LOGGED_IN && state != GameState.LOADING)
		{
			resetClogVarpBaseline();
		}
	}

	@Subscribe
	public void onScriptPreFired(ScriptPreFired event)
	{
		ClogPopupSuppressor suppressor = clogSuppressor;
		if (suppressor != null)
		{
			suppressor.onScriptPreFired(event.getScriptId());
		}
	}

	@Subscribe
	public void onBeforeRender(BeforeRender event)
	{
		ClogPopupSuppressor suppressor = clogSuppressor;
		if (suppressor != null)
		{
			suppressor.onBeforeRender(isInWilderness());
		}
	}

	@Subscribe
	public void onGameTick(GameTick event)
	{
		// Expire stale dedup & CLog correlation entries
		long now = System.currentTimeMillis();
		dedupLootKeys.entrySet().removeIf(e -> now - e.getValue().timestampMs > 5000L);
		killCountTracker.expireStale(now);
		clogSuppressor.expireStale(now);

		// Poll Collection Log Overview VarPs once per tick (after all VarP packets for this tick have landed)
		pollCollectionLogOverviewVarps();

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
			case "wanted":
			case "wildy":
			case "wilderness":
				String subArg = (event.getArguments() != null && event.getArguments().length > 1)
					? event.getArguments()[1].toLowerCase(Locale.ROOT)
					: "";
				triggerPreviewWantedVariant(subArg);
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

		Set<String> whitelist = filterStore.getParsedWhitelist();
		Set<String> blacklist = filterStore.getParsedBlacklist();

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

			boolean untradeable = comp != null && !comp.isTradeable();
			long unitPrice = itemManager.getItemPrice(itemId);
			if (unitPrice <= 0 && config.fallbackToHighAlch() && comp != null)
			{
				unitPrice = comp.getHaPrice();
			}
			long evalValue = config.useStackValue() ? unitPrice * qty : unitPrice;

			DropTier tier = evaluateDropTier(config, itemName, itemId, evalValue, whitelist, blacklist);
			if (tier == null)
			{
				continue;
			}

			boolean isWhitelisted = RareUntradeables.matchesCustomList(itemName, itemId, whitelist);
			boolean isPetItem = RareUntradeables.isKnownPetName(itemName);
			boolean isClog = killCountTracker.consumeNewClogFlag(itemName);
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

	static DropTier evaluateDropTier(
		VarrockHeraldConfig cfg,
		String itemName,
		int itemId,
		long evalValue,
		Set<String> whitelist,
		Set<String> blacklist
	)
	{
		if (RareUntradeables.matchesCustomList(itemName, itemId, blacklist))
		{
			return null;
		}
		boolean isWhitelisted = RareUntradeables.matchesCustomList(itemName, itemId, whitelist);
		boolean isPetItem = RareUntradeables.isKnownPetName(itemName);
		if (isPetItem)
		{
			return (cfg.enablePets() || isWhitelisted) ? DropTier.PET_UNTRADEABLE : null;
		}
		boolean isCuratedRare = cfg.enableRareUntradeables()
			&& RareUntradeables.isCuratedRareUntradeable(itemName);

		if (cfg.mythicThreshold() > 0 && evalValue >= cfg.mythicThreshold())
		{
			return DropTier.MYTHIC;
		}
		if (isCuratedRare)
		{
			return DropTier.PET_UNTRADEABLE;
		}
		if (cfg.legendaryThreshold() > 0 && evalValue >= cfg.legendaryThreshold())
		{
			return DropTier.LEGENDARY;
		}
		if (cfg.epicThreshold() > 0 && evalValue >= cfg.epicThreshold())
		{
			return DropTier.EPIC;
		}
		if (cfg.rareThreshold() > 0 && evalValue >= cfg.rareThreshold())
		{
			return DropTier.RARE;
		}
		if (isWhitelisted)
		{
			return DropTier.RARE;
		}
		return null;
	}

	private void stageDrop(String source, HeraldEdition.FeaturedDrop drop, boolean newClog)
	{
		clogSuppressor.markCelebrated(drop.getItemName());
		synchronized (batchLock)
		{
			pendingBatch.add(new PendingDrop(source, drop, newClog));
			scheduleBatchFlushLocked();
		}
	}

	private void pollCollectionLogOverviewVarps()
	{
		if (client.getGameState() != GameState.LOGGED_IN)
		{
			return;
		}
		int item0 = client.getVarpValue(VarPlayerID.COLLECTION_OVERVIEW_LAST_ITEM0);
		int date0 = client.getVarpValue(VarPlayerID.COLLECTION_OVERVIEW_LAST_ITEM0_DATE);

		if (!clogVarpBaselineReady)
		{
			if (item0 != lastClogOverviewItem0 || date0 != lastClogOverviewDate0)
			{
				lastClogOverviewItem0 = item0;
				lastClogOverviewDate0 = date0;
				clogVarpStableTicks = 0;
			}
			else
			{
				clogVarpStableTicks++;
				if (clogVarpStableTicks >= CLOG_VARP_BASELINE_TICKS)
				{
					clogVarpBaselineReady = true;
				}
			}
			return;
		}

		if (item0 <= 0 || item0 == lastClogOverviewItem0)
		{
			return;
		}

		int[] currentSlots = new int[CLOG_RECENT_ITEM_VARPS.length];
		for (int i = 0; i < CLOG_RECENT_ITEM_VARPS.length; i++)
		{
			currentSlots[i] = client.getVarpValue(CLOG_RECENT_ITEM_VARPS[i]);
		}
		int date1 = client.getVarpValue(VarPlayerID.COLLECTION_OVERVIEW_LAST_ITEM1_DATE);
		List<Integer> newlyUnlocked = extractNewlyShiftedClogItemIds(
			lastClogOverviewItem0,
			lastClogOverviewDate0,
			currentSlots,
			date0,
			date1
		);
		lastClogOverviewItem0 = item0;
		lastClogOverviewDate0 = date0;

		for (int rawItemId : newlyUnlocked)
		{
			int canonId = itemManager.canonicalize(rawItemId);
			ItemComposition comp = itemManager.getItemComposition(canonId);
			if (comp != null && comp.getName() != null && !comp.getName().isBlank() && !"null".equalsIgnoreCase(comp.getName()))
			{
				handleNewClogDetected(comp.getName());
			}
		}
	}

	private void handleNewClogDetected(String itemName)
	{
		String key = KillCountTracker.normalizeItemKey(itemName);
		if (key.isEmpty())
		{
			return;
		}
		// An account can unlock each Collection Log entry at most once; ignore duplicate signals across Chat / Popup / VarP
		if (!seenClogUnlocks.add(key))
		{
			return;
		}
		killCountTracker.recordNewClogItem(itemName);
		clogSuppressor.invalidateCache();
		stampRecentEditionAsNewClog(itemName);
	}

	private void stampRecentEditionAsNewClog(String itemName)
	{
		if (KillCountTracker.normalizeItemKey(itemName).isEmpty())
		{
			return;
		}
		long now = System.currentTimeMillis();
		for (HeraldEdition edition : historyStore.getEditions())
		{
			if (now - edition.getTimestamp() > 15_000L || edition.getTimestamp() < clogSessionStartMs)
			{
				break;
			}
			if (edition.getDrops() == null)
			{
				continue;
			}
			for (HeraldEdition.FeaturedDrop drop : edition.getDrops())
			{
				if (KillCountTracker.clogItemNamesMatch(drop.getItemName(), itemName))
				{
					killCountTracker.consumeNewClogFlag(itemName);
					if (edition.isNewCollectionLog())
					{
						return;
					}
					edition.setNewCollectionLog(true);
					historyStore.persist();
					VarrockHeraldPanel p = panel;
					if (p != null)
					{
						p.rebuildArchiveTab();
					}
					return;
				}
			}
		}
	}

	private void stagePendingPetChat(String source)
	{
		synchronized (batchLock)
		{
			pendingPetChat = true;
			pendingPetChatSource = source;
			scheduleBatchFlushLocked();
		}
	}

	private void scheduleBatchFlushLocked()
	{
		if (batchFlushFuture != null && !batchFlushFuture.isDone())
		{
			batchFlushFuture.cancel(false);
		}
		batchFlushFuture = executor.schedule(this::flushBatch, 350L, TimeUnit.MILLISECONDS);
	}

	private void cancelPendingBatch()
	{
		synchronized (batchLock)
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
		synchronized (batchLock)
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
						: killCountTracker.getFreshBossSource("Gielinor");
					String src = !batch.isEmpty() ? batch.get(0).source : fallbackSrc;
					RareUntradeables.PetInfo petInfo = killCountTracker.resolveRecentClogPet();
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
					Set<String> blacklist = filterStore.getParsedBlacklist();
					Set<String> whitelist = filterStore.getParsedWhitelist();
					boolean isWhitelisted = RareUntradeables.matchesCustomList(petName, petId, whitelist);
					if ((config.enablePets() || isWhitelisted)
						&& !RareUntradeables.matchesCustomList(petName, petId, blacklist))
					{
						boolean petClog = killCountTracker.consumeNewClogFlag(petName);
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

			List<List<PendingDrop>> plannedEditions = planBatchEditions(batch, config.doubleEditionMinTier());
			Set<String> publishedKeys = new HashSet<>();
			for (List<PendingDrop> group : plannedEditions)
			{
				for (PendingDrop p : group)
				{
					String key = KillCountTracker.normalizeItemKey(p.drop.getItemName());
					if (!key.isEmpty())
					{
						publishedKeys.add(key);
					}
				}
			}
			long flushNow = System.currentTimeMillis();
			for (PendingDrop p : batch)
			{
				String name = p.drop.getItemName();
				String key = KillCountTracker.normalizeItemKey(name);
				if (!key.isEmpty() && !publishedKeys.contains(key))
				{
					clogSuppressor.markSkipped(name, flushNow);
				}
			}

			String playerName = getLocalPlayerName();
			int accountType = getLocalAccountType();

			for (List<PendingDrop> group : plannedEditions)
			{
				if (group.size() >= 2)
				{
					PendingDrop first = group.get(0);
					PendingDrop second = group.get(1);
					boolean firstClog = killCountTracker.consumeNewClogFlag(first.drop.getItemName());
					boolean secondClog = killCountTracker.consumeNewClogFlag(second.drop.getItemName());
					boolean anyClog = first.newClog || second.newClog || firstClog || secondClog;
					int kc = killCountTracker.resolveKillCount(first.source);
					List<HeraldEdition.FeaturedDrop> pair = List.of(first.drop, second.drop);
					publishRealEdition(playerName, accountType, first.source, kc, anyClog, pair);
				}
				else if (group.size() == 1)
				{
					PendingDrop only = group.get(0);
					boolean clog = killCountTracker.consumeNewClogFlag(only.drop.getItemName()) || only.newClog;
					int kc = killCountTracker.resolveKillCount(only.source);
					publishRealEdition(playerName, accountType, only.source, kc, clog, Collections.singletonList(only.drop));
				}
			}
		});
	}

	static List<List<PendingDrop>> planBatchEditions(
		List<PendingDrop> batch,
		VarrockHeraldConfig.DoubleEditionMinTier doubleMinTier
	)
	{
		if (batch == null || batch.isEmpty())
		{
			return Collections.emptyList();
		}

		List<PendingDrop> sorted = new ArrayList<>(batch);
		sorted.sort(Comparator
			.comparingInt((PendingDrop p) -> p.drop.getTier().getIntensity()).reversed()
			.thenComparing(Comparator.comparingInt(VarrockHeraldPlugin::topTierTieBreaker).reversed())
			.thenComparing(Comparator.comparing((PendingDrop p) -> p.drop.isWishListed()).reversed())
			.thenComparing(Comparator.comparingLong((PendingDrop p) -> p.drop.getTotalValue()).reversed()));

		VarrockHeraldConfig.DoubleEditionMinTier effectiveMin = doubleMinTier != null
			? doubleMinTier
			: VarrockHeraldConfig.DoubleEditionMinTier.LEGENDARY;

		List<List<PendingDrop>> editions = new ArrayList<>();
		if (effectiveMin == VarrockHeraldConfig.DoubleEditionMinTier.OFF)
		{
			editions.add(Collections.singletonList(sorted.get(0)));
			// Never silently swallow a simultaneous Legendary+, Mythic, or Pet/Relic when Double mode is disabled
			for (int i = 1; i < sorted.size(); i++)
			{
				PendingDrop extra = sorted.get(i);
				if (extra.drop.getTier().getIntensity() >= DropTier.LEGENDARY.getIntensity())
				{
					editions.add(Collections.singletonList(extra));
				}
			}
			return editions;
		}

		int minIntensity = effectiveMin.getMinIntensity();
		List<PendingDrop> doubleEligible = new ArrayList<>();
		for (PendingDrop p : sorted)
		{
			if (p.drop.getTier().getIntensity() >= minIntensity)
			{
				doubleEligible.add(p);
			}
		}

		if (doubleEligible.size() >= 2)
		{
			editions.add(List.of(doubleEligible.get(0), doubleEligible.get(1)));
			// Preserve genuine 3+ high-tier jackpots (e.g. triple unique or Raid unique + Pet) while ignoring low-tier side loot
			for (int i = 2; i < doubleEligible.size(); i++)
			{
				editions.add(Collections.singletonList(doubleEligible.get(i)));
			}
		}
		else
		{
			// Only publish the highest-tier / highest-value drop; ignore lower-tier side loot from the same kill
			editions.add(Collections.singletonList(sorted.get(0)));
		}

		return editions;
	}

	private static int topTierTieBreaker(PendingDrop p)
	{
		if (p.drop.getTier() == DropTier.MYTHIC)
		{
			return 2;
		}
		if (p.drop.isPet())
		{
			return 1;
		}
		return 0;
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
		boolean wildy = isInWilderness();
		int wildyLevel = wildy ? getWildernessLevel() : 0;
		HeraldEdition edition = HeraldEdition.create(
			issueNo,
			playerName,
			accountType,
			source,
			kc,
			newClog,
			drops,
			wildy,
			wildyLevel
		);
		attachLocalPortrait(edition);

		for (HeraldEdition.FeaturedDrop d : drops)
		{
			clogSuppressor.markCelebrated(d.getItemName());
		}

		historyStore.record(edition);
		VarrockHeraldPanel p = panel;
		if (p != null)
		{
			p.rebuildArchiveTab();
		}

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
			boolean wildy = isInWilderness();
			int wildyLevel = wildy ? getWildernessLevel() : 0;

			HeraldEdition edition = HeraldEdition.create(
				issueNo,
				PREVIEW_PLAYER_NAME,
				accountType,
				source,
				kc,
				tier.getIntensity() >= 3,
				Collections.singletonList(sample),
				wildy,
				wildyLevel
			);
			attachLocalPortrait(edition);
			overlay.enqueue(edition, true, false, resolveOverlayPlacement(wildy, config.wildernessMode()));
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
			boolean wildy = isInWilderness();
			int wildyLevel = wildy ? getWildernessLevel() : 0;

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
				pair,
				wildy,
				wildyLevel
			);
			attachLocalPortrait(edition);
			overlay.enqueue(edition, true, false, resolveOverlayPlacement(wildy, config.wildernessMode()));
			if (config.localChatAnnouncement())
			{
				sendLocalChatAnnouncement(edition, "");
			}
		});
	}

	public void triggerPreviewWanted()
	{
		triggerPreviewWantedVariant("");
	}

	private void triggerPreviewWantedVariant(String variant)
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
			boolean forceCompact = "compact".equals(variant) || "chat".equals(variant);
			boolean isDouble = "double".equals(variant) || "twin".equals(variant);

			List<HeraldEdition.FeaturedDrop> drops;
			boolean newClog = true;
			if (isDouble)
			{
				drops = List.of(
					new HeraldEdition.FeaturedDrop(
						PREVIEW_VOIDWAKER_GEM, "Voidwaker gem", 1, 42_500_000L, DropTier.LEGENDARY,
						false, false, filterStore.isWhitelistedName("Voidwaker gem"), "1/912"
					),
					buildPreviewDrop(DropTier.PET_UNTRADEABLE)
				);
			}
			else if ("rare".equals(variant))
			{
				drops = Collections.singletonList(buildPreviewDrop(DropTier.RARE));
				newClog = false;
			}
			else if ("epic".equals(variant))
			{
				drops = Collections.singletonList(buildPreviewDrop(DropTier.EPIC));
				newClog = false;
			}
			else if ("mythic".equals(variant))
			{
				drops = Collections.singletonList(buildPreviewDrop(DropTier.MYTHIC));
			}
			else if ("pet".equals(variant))
			{
				drops = Collections.singletonList(buildPreviewDrop(DropTier.PET_UNTRADEABLE));
			}
			else
			{
				drops = Collections.singletonList(new HeraldEdition.FeaturedDrop(
					PREVIEW_VOIDWAKER_GEM,
					"Voidwaker gem",
					1,
					42_500_000L,
					DropTier.LEGENDARY,
					false,
					false,
					filterStore.isWhitelistedName("Voidwaker gem"),
					"1/912"
				));
			}

			int liveWildyLevel = isInWilderness() ? getWildernessLevel() : 0;
			int previewLevel = liveWildyLevel > 0 ? liveWildyLevel : 29;
			HeraldEdition edition = HeraldEdition.create(
				issueNo,
				PREVIEW_PLAYER_NAME,
				accountType,
				"Spindel",
				318,
				newClog,
				drops,
				true,
				previewLevel
			);
			attachLocalPortrait(edition);

			VarrockHeraldOverlay.Placement placement = forceCompact
				? VarrockHeraldOverlay.Placement.ABOVE_CHATBOX
				: resolveOverlayPlacement(isInWilderness(), config.wildernessMode());
			overlay.enqueue(edition, true, false, placement);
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
		if (!config.autoScreenshot() || !shouldTakeScreenshot(edition.getPrimaryTier(), config.screenshotMinTier()))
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

	static boolean shouldTakeScreenshot(DropTier primary, DropTier minTier)
	{
		if (primary == null || minTier == null)
		{
			return false;
		}
		if (minTier == DropTier.PET_UNTRADEABLE)
		{
			return primary == DropTier.PET_UNTRADEABLE;
		}
		return primary.getIntensity() >= minTier.getIntensity();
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

	private int getWildernessLevel()
	{
		if (client.getGameState() != GameState.LOGGED_IN)
		{
			return 0;
		}
		try
		{
			Widget w = client.getWidget(InterfaceID.PvpIcons.WILDERNESSLEVEL);
			if (w == null || w.isHidden())
			{
				return 0;
			}
			return parseWildernessLevelText(w.getText());
		}
		catch (Exception ignored)
		{
			return 0;
		}
	}

	static int parseWildernessLevelText(String rawText)
	{
		if (rawText == null || rawText.isBlank())
		{
			return 0;
		}
		String clean = Text.removeTags(rawText.replace("<br>", " "));
		int idx = clean.toLowerCase(Locale.ROOT).indexOf("level:");
		String scan = idx >= 0 ? clean.substring(idx + 6) : clean;
		StringBuilder digits = new StringBuilder();
		for (int i = 0; i < scan.length(); i++)
		{
			char c = scan.charAt(i);
			if (Character.isDigit(c))
			{
				digits.append(c);
			}
			else if (digits.length() > 0)
			{
				break;
			}
		}
		if (digits.length() == 0)
		{
			return 0;
		}
		try
		{
			int level = Integer.parseInt(digits.toString());
			return (level > 0 && level <= 60) ? level : 0;
		}
		catch (NumberFormatException ignored)
		{
			return 0;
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

	static String extractClogNotificationItemName(String notificationMainText)
	{
		return ClogPopupSuppressor.extractClogNotificationItemName(notificationMainText);
	}

	static List<Integer> extractNewlyShiftedClogItemIds(
		int prevItem0,
		int prevDate0,
		int[] currentSlots,
		int date0,
		int date1
	)
	{
		if (currentSlots == null || currentSlots.length == 0 || currentSlots[0] <= 0 || currentSlots[0] == prevItem0)
		{
			return Collections.emptyList();
		}
		if (prevItem0 <= 0)
		{
			// Brand-new 0-CLog account: single first unlock [A, 0, 0, 0]
			if (currentSlots.length < 2 || currentSlots[1] <= 0)
			{
				return Collections.singletonList(currentSlots[0]);
			}
			// Simultaneous double first-ever unlock [B, A, 0, 0] with matching timestamp
			if ((currentSlots.length < 3 || currentSlots[2] <= 0) && date0 > 0 && date0 == date1)
			{
				return List.of(currentSlots[0], currentSlots[1]);
			}
			// Otherwise this is late baseline hydration of an established account (e.g. slow login / UI sync) -> do not fire
			return Collections.emptyList();
		}

		for (int i = 1; i < currentSlots.length; i++)
		{
			if (currentSlots[i] == prevItem0)
			{
				List<Integer> shifted = new ArrayList<>(i);
				for (int j = 0; j < i; j++)
				{
					if (currentSlots[j] > 0)
					{
						shifted.add(currentSlots[j]);
					}
				}
				return shifted;
			}
		}

		// Fallback if 4+ unlocks shifted prevItem0 out of the 4-slot window (require non-decreasing date if dates are populated)
		if (prevDate0 > 0 && date0 > 0 && date0 < prevDate0)
		{
			return Collections.emptyList();
		}
		return Collections.singletonList(currentSlots[0]);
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

	static final class PendingDrop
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
