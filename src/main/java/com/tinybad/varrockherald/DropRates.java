package com.tinybad.varrockherald;

import com.google.gson.JsonArray;
import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Offline OSRS drop-rate resolver backed by:
 * 1. A bundled OSRS Wiki drop-rates.json dataset covering all monsters, bosses, superiors, and clue caskets
 *    (zero runtime network calls, 100% RuneLite Plugin Hub compliant).
 * 2. Curated raid/special overrides (CoX, ToB, ToA, CG, Nex, DT2, pets) for point-scaled activities.
 */
@Slf4j
public final class DropRates
{
	private static final String DATASET_RESOURCE = "data/drop-rates.json";

	@Getter
	@RequiredArgsConstructor
	public static final class RateInfo
	{
		private final String display;
		private final int denominator;
	}

	private static final Map<String, RateInfo> CURATED_OVERRIDES = new HashMap<>();
	private static final Map<String, RateInfo> CURATED_BY_ITEM = new HashMap<>();
	private static final Map<String, Map<String, RateInfo>> WIKI_BY_SOURCE = new HashMap<>();
	private static final Map<String, RateInfo> WIKI_ITEM_FALLBACK = new HashMap<>();
	private static volatile boolean datasetLoaded = false;

	static
	{
		initCuratedOverrides();
	}

	private DropRates()
	{
	}

	public static synchronized void ensureLoaded(Gson gson)
	{
		if (datasetLoaded || gson == null)
		{
			return;
		}
		loadBundledWikiDataset(gson);
		datasetLoaded = true;
	}

	private static void override(String itemName, String display, int denom)
	{
		CURATED_OVERRIDES.put(itemName.toLowerCase(Locale.ROOT), new RateInfo(display, denom));
	}

	private static void fallbackItem(String itemName, String display, int denom)
	{
		CURATED_BY_ITEM.put(itemName.toLowerCase(Locale.ROOT), new RateInfo(display, denom));
	}

	private static void initCuratedOverrides()
	{
		// Point-scaled Raids & special activities where human-readable purple/point rates beat raw sub-rolls
		override("twisted bow", "~1/1,035", 1035);
		override("elder maul", "~1/1,035", 1035);
		override("kodai insignia", "~1/1,035", 1035);
		override("dragon claws", "~1/345", 345);
		override("ancestral hat", "~1/345", 345);
		override("ancestral robe top", "~1/345", 345);
		override("ancestral robe bottom", "~1/345", 345);
		override("dragon hunter crossbow", "~1/345", 345);
		override("twisted buckler", "~1/259", 259);
		override("dinh's bulwark", "~1/345", 345);
		override("dexterous prayer scroll", "~1/52", 52);
		override("arcane prayer scroll", "~1/52", 52);
		override("olmlet", "1/53 purple", 53);

		override("scythe of vitur (uncharged)", "~1/173", 173);
		override("ghrazi rapier", "~1/86", 86);
		override("sanguinesti staff (uncharged)", "~1/86", 86);
		override("justiciar faceguard", "~1/86", 86);
		override("justiciar chestguard", "~1/86", 86);
		override("justiciar legguards", "~1/86", 86);
		override("avernic defender hilt", "~1/22", 22);
		override("lil' zik", "1/650", 650);

		override("tumeken's shadow (uncharged)", "1/24 purple", 300);
		override("masori mask", "1/12 purple", 150);
		override("masori body", "1/12 purple", 150);
		override("masori chaps", "1/12 purple", 150);
		override("elidinis' ward", "1/8 purple", 100);
		override("osmumten's fang", "1/3.4 purple", 45);
		override("lightbearer", "1/3.4 purple", 45);
		override("tumeken's guardian", "~1/1,000", 1000);
		override("abyssal orphan", "1/2,560", 2560);

		// Reliable item-only fallbacks for pets & iconic uniques when source name is generic/unknown
		fallbackItem("enhanced crystal weapon seed", "1/400", 400);
		fallbackItem("crystal armour seed", "1/50", 50);
		fallbackItem("youngllef", "1/800", 800);
		fallbackItem("torva full helm (damaged)", "~1/258", 258);
		fallbackItem("torva platebody (damaged)", "~1/258", 258);
		fallbackItem("torva platelegs (damaged)", "~1/258", 258);
		fallbackItem("zaryte vambraces", "~1/172", 172);
		fallbackItem("nihil horn", "~1/258", 258);
		fallbackItem("ancient hilt", "~1/516", 516);
		fallbackItem("nexling", "1/500", 500);
		fallbackItem("pet general graardor", "1/5,000", 5000);
		fallbackItem("pet kree'arra", "1/5,000", 5000);
		fallbackItem("pet zilyana", "1/5,000", 5000);
		fallbackItem("pet k'ril tsutsaroth", "1/5,000", 5000);
		fallbackItem("pet snakeling", "1/4,000", 4000);
		fallbackItem("vorki", "1/3,000", 3000);
		fallbackItem("butch", "1/3,000", 3000);
		fallbackItem("baron", "1/2,500", 2500);
		fallbackItem("wisp", "1/2,000", 2000);
		fallbackItem("lil'viathan", "1/2,500", 2500);
		fallbackItem("hellpuppy", "1/3,000", 3000);
		fallbackItem("ikkle hydra", "1/3,000", 3000);
		fallbackItem("nid", "1/3,000", 3000);
		fallbackItem("pet kraken", "1/3,000", 3000);
		fallbackItem("pet dark core", "1/5,000", 5000);
		fallbackItem("little nightmare", "1/1,400", 1400);
		fallbackItem("muphin", "1/2,500", 2500);
		fallbackItem("bloodhound", "1/1,000", 1000);
		fallbackItem("phoenix", "1/5,000", 5000);
		fallbackItem("baby mole", "1/3,000", 3000);
		fallbackItem("prince black dragon", "1/3,000", 3000);
		fallbackItem("kalphite princess", "1/3,000", 3000);
		fallbackItem("skotos", "1/65", 65);
		fallbackItem("sraracha", "1/3,000", 3000);
		fallbackItem("smolcano", "1/2,250", 2250);
		fallbackItem("tiny tempor", "1/8,000", 8000);
		fallbackItem("abyssal protector", "1/4,000", 4000);
		fallbackItem("abyssal orphan", "1/2,560", 2560);
		fallbackItem("tzrek-jad", "1/200", 200);
		fallbackItem("jal-nib-rek", "1/100", 100);
		fallbackItem("dragon warhammer", "1/3,000", 3000);
		fallbackItem("imbued heart", "~1/350", 350);
		fallbackItem("eternal gem", "~1/350", 350);
	}

	private static void loadBundledWikiDataset(Gson gson)
	{
		try (InputStream is = VarrockHeraldPlugin.class.getResourceAsStream(DATASET_RESOURCE))
		{
			if (is == null)
			{
				log.warn("Bundled drop-rates dataset {} not found", DATASET_RESOURCE);
				return;
			}
			JsonObject root = gson.fromJson(new InputStreamReader(is, StandardCharsets.UTF_8), JsonObject.class);
			if (root == null)
			{
				return;
			}
			Map<String, Integer> itemSourceCount = new HashMap<>();
			int loadedPairs = 0;

			for (Map.Entry<String, JsonElement> srcEntry : root.entrySet())
			{
				if (!srcEntry.getValue().isJsonObject())
				{
					continue;
				}
				String srcKey = srcEntry.getKey().trim().toLowerCase(Locale.ROOT);
				JsonObject itemsObj = srcEntry.getValue().getAsJsonObject();
				Map<String, RateInfo> itemMap = new HashMap<>(itemsObj.size() * 2);

				for (Map.Entry<String, JsonElement> itemEntry : itemsObj.entrySet())
				{
					String itemKey = itemEntry.getKey().trim().toLowerCase(Locale.ROOT);
					RateInfo info = parseJsonRate(itemEntry.getValue());
					if (info == null)
					{
						continue;
					}
					itemMap.put(itemKey, info);
					loadedPairs++;

					int count = itemSourceCount.merge(itemKey, 1, Integer::sum);
					if (count == 1)
					{
						WIKI_ITEM_FALLBACK.put(itemKey, info);
					}
					else if (count == 2)
					{
						// Only keep item-only fallback when an item has a unique source so common multi-monster
						// drops never display the wrong monster's rate when source is unknown.
						WIKI_ITEM_FALLBACK.remove(itemKey);
					}
				}
				if (!itemMap.isEmpty())
				{
					WIKI_BY_SOURCE.put(srcKey, itemMap);
				}
			}
			log.debug("Loaded {} OSRS Wiki drop rates across {} sources", loadedPairs, WIKI_BY_SOURCE.size());
		}
		catch (Exception ex)
		{
			log.warn("Failed to load bundled drop-rates dataset {}", DATASET_RESOURCE, ex);
		}
	}

	private static RateInfo parseJsonRate(JsonElement el)
	{
		if (el == null || el.isJsonNull())
		{
			return null;
		}
		if (el.isJsonPrimitive() && el.getAsJsonPrimitive().isNumber())
		{
			double d = el.getAsDouble();
			if (d < 1.0)
			{
				return null;
			}
			return new RateInfo(formatSingleRate(d), Math.max(1, (int) Math.round(d)));
		}
		if (el.isJsonArray())
		{
			JsonArray arr = el.getAsJsonArray();
			if (arr.size() >= 2)
			{
				double lo = arr.get(0).getAsDouble();
				double hi = arr.get(1).getAsDouble();
				if (lo >= 1.0 && hi >= lo)
				{
					String disp = formatSingleRate(lo) + "-" + formatSingleRate(hi);
					int midDenom = Math.max(1, (int) Math.round((lo + hi) * 0.5));
					return new RateInfo(disp, midDenom);
				}
			}
		}
		return null;
	}

	private static String formatSingleRate(double denom)
	{
		if (denom >= 100.0 || Math.abs(denom - Math.round(denom)) < 0.05)
		{
			return String.format(Locale.US, "1/%,d", Math.round(denom));
		}
		return String.format(Locale.US, "1/%.1f", denom);
	}

	public static RateInfo lookup(String sourceName, String itemName)
	{
		if (itemName == null || itemName.isBlank())
		{
			return null;
		}
		String itemKey = itemName.trim().toLowerCase(Locale.ROOT);
		String baseItemKey = stripParenthetical(itemKey);

		// 1. Curated point-scaled Raid overrides
		RateInfo raidOverride = CURATED_OVERRIDES.get(itemKey);
		if (raidOverride != null)
		{
			return raidOverride;
		}

		// 2. Exact source + item lookup in full OSRS Wiki offline dataset
		if (sourceName != null && !sourceName.isBlank())
		{
			String srcKey = normalizeSource(sourceName);
			Map<String, RateInfo> srcMap = WIKI_BY_SOURCE.get(srcKey);
			if (srcMap == null && srcKey.endsWith("s"))
			{
				srcMap = WIKI_BY_SOURCE.get(srcKey.substring(0, srcKey.length() - 1));
			}
			if (srcMap != null)
			{
				RateInfo exact = srcMap.get(itemKey);
				if (exact != null)
				{
					return exact;
				}
				if (baseItemKey != null)
				{
					RateInfo stripped = srcMap.get(baseItemKey);
					if (stripped != null)
					{
						return stripped;
					}
				}
			}
		}

		// 3. Unique-source item fallback from Wiki dataset
		RateInfo uniqueWiki = WIKI_ITEM_FALLBACK.get(itemKey);
		if (uniqueWiki != null)
		{
			return uniqueWiki;
		}
		if (baseItemKey != null)
		{
			RateInfo uniqueStripped = WIKI_ITEM_FALLBACK.get(baseItemKey);
			if (uniqueStripped != null)
			{
				return uniqueStripped;
			}
		}

		// 4. Curated fallback for pets & iconic uniques when source name is unknown
		RateInfo curated = CURATED_BY_ITEM.get(itemKey);
		if (curated != null)
		{
			return curated;
		}

		// 5. Classic OSRS family fallbacks
		if (itemKey.endsWith(" champion scroll"))
		{
			return new RateInfo("1/5,000", 5000);
		}
		if (itemKey.startsWith("jar of "))
		{
			return new RateInfo("~1/2,000", 2000);
		}
		if (itemKey.startsWith("3rd age "))
		{
			return new RateInfo("~1/42,000", 42000);
		}
		if (itemKey.contains("gilded "))
		{
			return new RateInfo("~1/3,600", 3600);
		}
		return null;
	}

	static String normalizeSource(String sourceName)
	{
		String s = sourceName.trim().toLowerCase(Locale.ROOT);
		if (s.startsWith("reward casket ("))
		{
			return s.replace("reward casket (", "clue scroll (");
		}
		if (s.equals("barrows chest") || s.equals("barrows brothers"))
		{
			return "barrows";
		}
		if (s.equals("moons of peril"))
		{
			return "lunar chest";
		}
		if (s.equals("great olm"))
		{
			return "chambers of xeric";
		}
		if (s.equals("verzik vitur"))
		{
			return "theatre of blood";
		}
		if (s.contains("wintertodt"))
		{
			return "wintertodt";
		}
		if (s.contains("tempoross"))
		{
			return "tempoross";
		}
		if (s.equals("rewards guardian") || s.contains("guardians of the rift"))
		{
			return "guardians of the rift";
		}
		return s;
	}

	private static String stripParenthetical(String itemKey)
	{
		int idx = itemKey.indexOf(" (");
		if (idx > 0)
		{
			return itemKey.substring(0, idx).trim();
		}
		return null;
	}
}
