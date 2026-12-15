package com.tinybad.varrockherald;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import net.runelite.api.Client;
import net.runelite.api.ItemComposition;
import net.runelite.api.ScriptID;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.gameval.VarClientID;
import net.runelite.api.widgets.Widget;
import net.runelite.client.game.ItemManager;
import net.runelite.client.util.Text;
import net.runelite.http.api.item.ItemPrice;

/**
 * Encapsulates native OSRS Collection Log popup suppression on the ClientThread.
 * Only hides the native popup when The Varrock Herald celebrates that exact item,
 * leaving skipped side-loot, uncelebrated CLogs, shop unlocks, and Combat Achievements visible.
 */
final class ClogPopupSuppressor
{
	private static final String COLLECTION_LOG_NOTIFICATION_TITLE = "Collection log";
	private static final String COLLECTION_LOG_NEW_ITEM_PREFIX = "New item:";
	private static final long CELEBRATION_WINDOW_MS = 10_000L;
	private static final long EXPIRE_WINDOW_MS = 12_000L;
	private static final long LOOT_ACTIVITY_WINDOW_MS = 3_000L;

	private static final int[] NATIVE_POPUP_PAINT_COMPONENTS = {
		InterfaceID.NotificationDisplay.BACKGROUND,
		InterfaceID.NotificationDisplay.FRAME,
		InterfaceID.NotificationDisplay.TITLE,
		InterfaceID.NotificationDisplay.TITLE_TEXT,
		InterfaceID.NotificationDisplay.MAIN,
		InterfaceID.NotificationDisplay.MAIN_TEXT
	};

	private final Client client;
	private final ItemManager itemManager;
	private final VarrockHeraldConfig config;
	private final HeraldItemFilterStore filterStore;
	private final Consumer<String> popupClogConsumer;

	private final Map<String, Long> celebratedClogItems = new HashMap<>();
	private final Map<String, Long> skippedBatchClogItems = new HashMap<>();
	private long lastLootOrKcMs = 0L;
	private String lastEvaluatedClogMain = null;
	private boolean lastEvaluatedClogShouldHide = false;
	private String lastNotifiedPopupMain = null;
	private boolean notificationStarted = false;
	private boolean nativePopupHiddenByUs = false;

	ClogPopupSuppressor(
		Client client,
		ItemManager itemManager,
		VarrockHeraldConfig config,
		HeraldItemFilterStore filterStore,
		Consumer<String> popupClogConsumer
	)
	{
		this.client = client;
		this.itemManager = itemManager;
		this.config = config;
		this.filterStore = filterStore;
		this.popupClogConsumer = popupClogConsumer;
	}

	void markLootOrKcActivity()
	{
		lastLootOrKcMs = System.currentTimeMillis();
	}

	void markCelebrated(String itemName)
	{
		String key = KillCountTracker.normalizeItemKey(itemName);
		if (key.isEmpty())
		{
			return;
		}
		skippedBatchClogItems.remove(key);
		celebratedClogItems.put(key, System.currentTimeMillis());
		lastEvaluatedClogMain = null;
	}

	void markSkipped(String itemName, long now)
	{
		String key = KillCountTracker.normalizeItemKey(itemName);
		if (key.isEmpty())
		{
			return;
		}
		celebratedClogItems.remove(key);
		skippedBatchClogItems.put(key, now);
		lastEvaluatedClogMain = null;
	}

	void invalidateCache()
	{
		lastEvaluatedClogMain = null;
	}

	void expireStale(long now)
	{
		celebratedClogItems.entrySet().removeIf(e -> now - e.getValue() > EXPIRE_WINDOW_MS);
		skippedBatchClogItems.entrySet().removeIf(e -> now - e.getValue() > EXPIRE_WINDOW_MS);
	}

	void onScriptPreFired(int scriptId)
	{
		if (scriptId == ScriptID.NOTIFICATION_START)
		{
			notificationStarted = true;
			return;
		}
		if (scriptId == ScriptID.NOTIFICATION_DELAY && notificationStarted)
		{
			notificationStarted = false;
			String title = client.getVarcStrValue(VarClientID.NOTIFICATION_TITLE);
			String cleanTitle = title != null ? Text.removeTags(title).trim() : "";
			if (!COLLECTION_LOG_NOTIFICATION_TITLE.equalsIgnoreCase(cleanTitle))
			{
				return;
			}
			String mainText = client.getVarcStrValue(VarClientID.NOTIFICATION_MAIN);
			if (mainText == null || mainText.isBlank() || mainText.equals(lastNotifiedPopupMain))
			{
				return;
			}
			lastNotifiedPopupMain = mainText;
			String itemName = extractClogNotificationItemName(mainText);
			if (itemName != null && popupClogConsumer != null)
			{
				popupClogConsumer.accept(itemName);
			}
		}
	}

	void onBeforeRender(boolean inWilderness)
	{
		int stage = client.getVarcIntValue(VarClientID.NOTIFICATION_STAGE);
		if (stage == 0)
		{
			// Notification is idle; ensure any previously hidden static paint widgets are restored once
			restoreNativePopupIfHidden();
			lastEvaluatedClogMain = null;
			lastNotifiedPopupMain = null;
			return;
		}

		String title = client.getVarcStrValue(VarClientID.NOTIFICATION_TITLE);
		String cleanTitle = title != null ? Text.removeTags(title).trim() : "";
		if (!COLLECTION_LOG_NOTIFICATION_TITLE.equalsIgnoreCase(cleanTitle))
		{
			lastNotifiedPopupMain = null;
			restoreNativePopupIfHidden();
			return;
		}

		String mainText = client.getVarcStrValue(VarClientID.NOTIFICATION_MAIN);
		if (mainText == null || mainText.isBlank())
		{
			lastNotifiedPopupMain = null;
			restoreNativePopupIfHidden();
			return;
		}

		if (!mainText.equals(lastNotifiedPopupMain))
		{
			lastNotifiedPopupMain = mainText;
			String itemName = extractClogNotificationItemName(mainText);
			if (itemName != null && popupClogConsumer != null)
			{
				popupClogConsumer.accept(itemName);
			}
		}

		if (!config.suppressNativeClogPopup())
		{
			restoreNativePopupIfHidden();
			return;
		}

		if (inWilderness)
		{
			VarrockHeraldConfig.WildernessMode mode = config.wildernessMode();
			if (mode == VarrockHeraldConfig.WildernessMode.DELAY_UNTIL_SAFE
				|| mode == VarrockHeraldConfig.WildernessMode.ARCHIVE_ONLY)
			{
				restoreNativePopupIfHidden();
				return;
			}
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

	void restoreNativePopupIfHidden()
	{
		if (!nativePopupHiddenByUs)
		{
			return;
		}
		setNativePopupPaintHidden(false);
		nativePopupHiddenByUs = false;
	}

	void reset()
	{
		restoreNativePopupIfHidden();
		celebratedClogItems.clear();
		skippedBatchClogItems.clear();
		lastLootOrKcMs = 0L;
		lastEvaluatedClogMain = null;
		lastEvaluatedClogShouldHide = false;
		lastNotifiedPopupMain = null;
		notificationStarted = false;
	}

	static String extractClogNotificationItemName(String notificationMainText)
	{
		if (notificationMainText == null || notificationMainText.isBlank())
		{
			return null;
		}
		String stripped = Text.removeTags(
			notificationMainText
				.replace("<br>", " ")
				.replace("<n>", " ")
		).replace('\u00A0', ' ').replaceAll("\\s+", " ").trim();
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
		String key = KillCountTracker.normalizeItemKey(itemName);
		long now = System.currentTimeMillis();
		Long celebratedAt = celebratedClogItems.get(key);
		if (celebratedAt != null && now - celebratedAt < CELEBRATION_WINDOW_MS)
		{
			return true;
		}
		Long skippedAt = skippedBatchClogItems.get(key);
		if (skippedAt != null && now - skippedAt < CELEBRATION_WINDOW_MS)
		{
			return false;
		}
		return willClogItemTriggerHerald(itemName, now);
	}

	private boolean willClogItemTriggerHerald(String itemName, long now)
	{
		Set<String> blacklist = filterStore.getParsedBlacklist();
		Set<String> whitelist = filterStore.getParsedWhitelist();

		// Pets always celebrate via chat or loot (including skilling pets with no loot event)
		RareUntradeables.PetInfo pet = RareUntradeables.resolvePetByName(itemName);
		if (pet != null)
		{
			return VarrockHeraldPlugin.evaluateDropTier(
				config, itemName, pet.getItemId(), 0L, whitelist, blacklist
			) != null;
		}

		// Non-pet CLogs only trigger Varrock Herald on actual loot/kill events (not shop purchases like MTA/Graceful)
		if (now - lastLootOrKcMs > LOOT_ACTIVITY_WINDOW_MS)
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
		if (matchedId > 0 && evalValue <= 0 && config.fallbackToHighAlch())
		{
			ItemComposition comp = itemManager.getItemComposition(matchedId);
			if (comp != null)
			{
				evalValue = comp.getHaPrice();
			}
		}

		return VarrockHeraldPlugin.evaluateDropTier(
			config, itemName, matchedId, evalValue, whitelist, blacklist
		) != null;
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
}
