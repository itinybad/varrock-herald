package com.tinybad.varrockherald;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import net.runelite.client.config.ConfigManager;

/**
 * Tracks recent boss/raid/clue kill counts, fresh boss sources, and short-lived
 * "New item added to your collection log" chat unlocks on the ClientThread.
 */
final class KillCountTracker
{
	private static final long BOSS_SOURCE_TTL_MS = 10_000L;
	private static final long CLOG_CONSUME_TTL_MS = 10_000L;
	private static final long CLOG_EXPIRE_TTL_MS = 15_000L;

	// Chat message regexes for KC & Collection Log (covers Raids, Minigames, Bosses & Clues)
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

	private final ConfigManager configManager;
	private final Map<String, Integer> recentKcBySource = new HashMap<>();
	private final Map<String, Long> recentNewClogItems = new HashMap<>();
	private String lastKnownBossSource = "Gielinor";
	private long lastBossSourceMs = 0L;

	KillCountTracker(ConfigManager configManager)
	{
		this.configManager = configManager;
	}

	void recordBossSource(String source)
	{
		if (source != null && !source.isBlank())
		{
			lastKnownBossSource = source;
			lastBossSourceMs = System.currentTimeMillis();
		}
	}

	String getFreshBossSource(String fallback)
	{
		if (lastKnownBossSource != null
			&& !lastKnownBossSource.isBlank()
			&& System.currentTimeMillis() - lastBossSourceMs <= BOSS_SOURCE_TTL_MS)
		{
			return lastKnownBossSource;
		}
		return fallback;
	}

	boolean recordKillCountFromChat(String cleanMessage)
	{
		if (cleanMessage == null || cleanMessage.isEmpty())
		{
			return false;
		}
		if (tryRecordBossKillCount(cleanMessage))
		{
			return true;
		}
		Matcher clueMatcher = CLUE_KC_PATTERN.matcher(cleanMessage);
		if (clueMatcher.find())
		{
			int kc = parseIntSafe(clueMatcher.group(1));
			String clueTier = clueMatcher.group(2).trim();
			if (kc > 0)
			{
				String key = ("clue scroll (" + clueTier + ")").toLowerCase(Locale.ROOT);
				recentKcBySource.put(key, kc);
				recordBossSource("Clue Scroll (" + clueTier + ")");
				return true;
			}
		}
		return false;
	}

	static String extractNewClogItemName(String cleanMessage)
	{
		if (cleanMessage == null || cleanMessage.isEmpty())
		{
			return null;
		}
		Matcher clogMatcher = NEW_CLOG_PATTERN.matcher(cleanMessage);
		if (clogMatcher.find())
		{
			String itemName = clogMatcher.group(1).replace('\u00A0', ' ').trim();
			return itemName.isEmpty() ? null : itemName;
		}
		return null;
	}

	static String normalizeItemKey(String raw)
	{
		if (raw == null)
		{
			return "";
		}
		return raw.replace('\u00A0', ' ').replaceAll("\\s+", " ").trim().toLowerCase(Locale.ROOT);
	}

	static String stripChargeSuffix(String normalizedKey)
	{
		if (normalizedKey == null || normalizedKey.isEmpty())
		{
			return "";
		}
		return normalizedKey.replaceFirst("\\s+\\((?:\\d+|uncharged|empty|full)\\)$", "").trim();
	}

	static boolean clogItemNamesMatch(String a, String b)
	{
		String keyA = normalizeItemKey(a);
		String keyB = normalizeItemKey(b);
		if (keyA.isEmpty() || keyB.isEmpty())
		{
			return false;
		}
		if (keyA.equals(keyB))
		{
			return true;
		}
		String baseA = stripChargeSuffix(keyA);
		String baseB = stripChargeSuffix(keyB);
		return !baseA.isEmpty() && baseA.equals(baseB);
	}

	boolean recordNewClogItem(String itemName)
	{
		String key = normalizeItemKey(itemName);
		if (key.isEmpty())
		{
			return false;
		}
		recentNewClogItems.put(key, System.currentTimeMillis());
		return true;
	}

	RareUntradeables.PetInfo resolveRecentClogPet()
	{
		long now = System.currentTimeMillis();
		for (Map.Entry<String, Long> e : recentNewClogItems.entrySet())
		{
			if (now - e.getValue() < CLOG_CONSUME_TTL_MS)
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

	boolean consumeNewClogFlag(String itemName)
	{
		String key = normalizeItemKey(itemName);
		if (key.isEmpty())
		{
			return false;
		}
		long now = System.currentTimeMillis();
		Long ts = recentNewClogItems.get(key);
		if (ts != null && now - ts < CLOG_CONSUME_TTL_MS)
		{
			recentNewClogItems.remove(key);
			return true;
		}
		String baseKey = stripChargeSuffix(key);
		if (!baseKey.equals(key))
		{
			Long baseTs = recentNewClogItems.get(baseKey);
			if (baseTs != null && now - baseTs < CLOG_CONSUME_TTL_MS)
			{
				recentNewClogItems.remove(baseKey);
				return true;
			}
		}
		return false;
	}

	int resolveKillCount(String source)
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

	void expireStale(long now)
	{
		recentNewClogItems.entrySet().removeIf(e -> now - e.getValue() > CLOG_EXPIRE_TTL_MS);
	}

	void reset()
	{
		recentKcBySource.clear();
		recentNewClogItems.clear();
		lastKnownBossSource = "Gielinor";
		lastBossSourceMs = 0L;
	}

	private boolean tryRecordBossKillCount(String clean)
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
			// Also store normalized raid/chest base names so Challenge/Hard/Expert Mode match LootReceived names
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

	private int lookupKillCountKey(String key)
	{
		Integer recent = recentKcBySource.get(key);
		if (recent != null && recent > 0)
		{
			return recent;
		}
		if (configManager == null)
		{
			return -1;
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
}
