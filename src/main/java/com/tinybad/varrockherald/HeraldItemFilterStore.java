package com.tinybad.varrockherald;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import javax.inject.Inject;
import javax.inject.Singleton;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import net.runelite.client.config.ConfigManager;

/**
 * Manages user-configurable Whitelist & Blacklist items with cached OSRS item IDs
 * so the Side Panel can display real item icons while remaining 100% synced with
 * VarrockHeraldConfig's customWhitelist and customBlacklist keys.
 */
@Singleton
public class HeraldItemFilterStore
{
	private static final String CONFIG_GROUP = VarrockHeraldConfig.GROUP;
	private static final String KEY_WHITELIST = "customWhitelist";
	private static final String KEY_BLACKLIST = "customBlacklist";
	private static final String KEY_ICON_CACHE = "filterIconIdsJson";

	private static final Type ICON_MAP_TYPE = new TypeToken<Map<String, Integer>>()
	{
	}.getType();

	@Getter
	@RequiredArgsConstructor
	public static final class FilterEntry
	{
		private final String displayName;
		private final int itemId;
	}

	private final ConfigManager configManager;
	private final VarrockHeraldConfig config;
	private final Gson gson;

	private final Map<String, Integer> iconCache = new LinkedHashMap<>();

	@Inject
	public HeraldItemFilterStore(ConfigManager configManager, VarrockHeraldConfig config, Gson gson)
	{
		this.configManager = configManager;
		this.config = config;
		this.gson = gson;
	}

	public synchronized void loadIconCache()
	{
		iconCache.clear();
		String raw = configManager.getConfiguration(CONFIG_GROUP, KEY_ICON_CACHE);
		if (raw == null || raw.isBlank())
		{
			return;
		}
		try
		{
			Map<String, Integer> loaded = gson.fromJson(raw, ICON_MAP_TYPE);
			if (loaded != null)
			{
				iconCache.putAll(loaded);
			}
		}
		catch (Exception ignored)
		{
		}
	}

	private synchronized void saveIconCache()
	{
		try
		{
			configManager.setConfiguration(CONFIG_GROUP, KEY_ICON_CACHE, gson.toJson(iconCache));
		}
		catch (Exception ignored)
		{
		}
	}

	public synchronized int getCachedItemId(String name)
	{
		if (name == null)
		{
			return -1;
		}
		String low = name.trim().toLowerCase(Locale.ROOT);
		Integer id = iconCache.get(low);
		if (id != null && id > 0)
		{
			return id;
		}
		RareUntradeables.PetInfo pet = RareUntradeables.resolvePetByName(low);
		return pet != null ? pet.getItemId() : -1;
	}

	public synchronized void rememberItemId(String name, int itemId)
	{
		if (name == null || name.isBlank() || itemId <= 0)
		{
			return;
		}
		iconCache.put(name.trim().toLowerCase(Locale.ROOT), itemId);
		saveIconCache();
	}

	public List<FilterEntry> getWhitelistEntries()
	{
		return parseEntries(config.customWhitelist());
	}

	public List<FilterEntry> getBlacklistEntries()
	{
		return parseEntries(config.customBlacklist());
	}

	public synchronized void addWhitelist(int itemId, String itemName)
	{
		if (itemName == null || itemName.isBlank())
		{
			return;
		}
		String clean = itemName.trim();
		rememberItemId(clean, itemId);
		// Ensure exact name, numeric ID, and matching wildcard rules in blacklist are cleared
		removeMatchingRules(KEY_BLACKLIST, config.customBlacklist(), clean, itemId);
		addToCsvKey(KEY_WHITELIST, config.customWhitelist(), clean);
	}

	public synchronized void removeWhitelist(String itemName)
	{
		removeFromCsvKey(KEY_WHITELIST, config.customWhitelist(), itemName);
	}

	public synchronized void addBlacklist(int itemId, String itemName)
	{
		if (itemName == null || itemName.isBlank())
		{
			return;
		}
		String clean = itemName.trim();
		rememberItemId(clean, itemId);
		// Ensure exact name, numeric ID, and matching wildcard rules in whitelist are cleared
		removeMatchingRules(KEY_WHITELIST, config.customWhitelist(), clean, itemId);
		addToCsvKey(KEY_BLACKLIST, config.customBlacklist(), clean);
	}

	public synchronized void removeBlacklist(String itemName)
	{
		removeFromCsvKey(KEY_BLACKLIST, config.customBlacklist(), itemName);
	}

	/**
	 * Removes exact name, matching cached item ID, and any wildcard rule in Blacklist that mutes this item.
	 */
	public synchronized void unmuteBlacklistItem(String itemName)
	{
		unmuteBlacklistItem(itemName, getCachedItemId(itemName));
	}

	public synchronized void unmuteBlacklistItem(String itemName, int explicitItemId)
	{
		removeMatchingRules(KEY_BLACKLIST, config.customBlacklist(), itemName, explicitItemId);
	}

	private void removeMatchingRules(String key, String currentCsv, String itemName, int explicitItemId)
	{
		if (itemName == null || itemName.isBlank())
		{
			return;
		}
		String low = itemName.trim().toLowerCase(Locale.ROOT);
		int resolvedId = explicitItemId > 0 ? explicitItemId : getCachedItemId(itemName);
		List<String> parts = splitRaw(currentCsv);
		boolean changed = parts.removeIf(p ->
			RareUntradeables.matchesCustomRule(p.trim().toLowerCase(Locale.ROOT), low, resolvedId));
		if (changed)
		{
			configManager.setConfiguration(CONFIG_GROUP, key, String.join(", ", parts));
		}
	}

	public Set<String> getParsedWhitelist()
	{
		return RareUntradeables.parseCustomList(config.customWhitelist());
	}

	public Set<String> getParsedBlacklist()
	{
		return RareUntradeables.parseCustomList(config.customBlacklist());
	}

	public boolean isBlacklistedName(String itemName)
	{
		return isBlacklistedName(itemName, getParsedBlacklist());
	}

	public boolean isBlacklistedName(String itemName, Set<String> parsedBlacklist)
	{
		return RareUntradeables.matchesCustomList(itemName, getCachedItemId(itemName), parsedBlacklist);
	}

	public boolean isWhitelistedName(String itemName)
	{
		Set<String> wl = RareUntradeables.parseCustomList(config.customWhitelist());
		return RareUntradeables.matchesCustomList(itemName, getCachedItemId(itemName), wl);
	}

	private List<FilterEntry> parseEntries(String csv)
	{
		List<FilterEntry> list = new ArrayList<>();
		if (csv == null || csv.isBlank())
		{
			return list;
		}
		Set<String> seen = new java.util.HashSet<>();
		for (String part : csv.split("[,\\r\\n]+"))
		{
			String trimmed = part.trim();
			if (trimmed.isEmpty())
			{
				continue;
			}
			String key = trimmed.toLowerCase(Locale.ROOT);
			if (seen.add(key))
			{
				int id = getCachedItemId(trimmed);
				if (id <= 0)
				{
					try
					{
						id = Integer.parseInt(trimmed);
					}
					catch (NumberFormatException ignored)
					{
					}
				}
				list.add(new FilterEntry(trimmed, id));
			}
		}
		return list;
	}

	private void addToCsvKey(String key, String currentCsv, String itemToAdd)
	{
		List<String> parts = splitRaw(currentCsv);
		String targetLow = itemToAdd.trim().toLowerCase(Locale.ROOT);
		for (String p : parts)
		{
			if (p.toLowerCase(Locale.ROOT).equals(targetLow))
			{
				return;
			}
		}
		parts.add(itemToAdd.trim());
		configManager.setConfiguration(CONFIG_GROUP, key, String.join(", ", parts));
	}

	private void removeFromCsvKey(String key, String currentCsv, String itemToRemove)
	{
		if (itemToRemove == null || itemToRemove.isBlank())
		{
			return;
		}
		String targetLow = itemToRemove.trim().toLowerCase(Locale.ROOT);
		List<String> parts = splitRaw(currentCsv);
		boolean changed = parts.removeIf(p -> p.toLowerCase(Locale.ROOT).equals(targetLow));
		if (changed)
		{
			configManager.setConfiguration(CONFIG_GROUP, key, String.join(", ", parts));
		}
	}

	private static List<String> splitRaw(String csv)
	{
		List<String> out = new ArrayList<>();
		if (csv == null || csv.isBlank())
		{
			return out;
		}
		for (String part : csv.split("[,\\r\\n]+"))
		{
			String trimmed = part.trim();
			if (!trimmed.isEmpty())
			{
				out.add(trimmed);
			}
		}
		return out;
	}
}
