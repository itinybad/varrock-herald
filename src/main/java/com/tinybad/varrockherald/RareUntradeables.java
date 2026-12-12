package com.tinybad.varrockherald;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

public final class RareUntradeables
{
	@Getter
	@RequiredArgsConstructor
	public static final class PetInfo
	{
		private final String name;
		private final int itemId;
	}

	private static final Map<String, PetInfo> PET_BY_NAME = new HashMap<>();
	private static final Map<String, PetInfo> PET_BY_SOURCE = new HashMap<>();
	private static final Set<String> SKILLING_PET_NAMES = new HashSet<>();

	static
	{
		// Real OSRS Pet Item IDs mapped by both pet name and source/boss name
		regPet("Olmlet", 20851, "chambers of xeric", "great olm");
		regPet("Lil' zik", 22473, "theatre of blood", "verzik vitur");
		regPet("Tumeken's guardian", 27352, "tombs of amascut");
		regPet("Pet chaos elemental", 11995, "chaos elemental", "chaos fanatic");
		regPet("Pet dagannoth supreme", 12643, "dagannoth supreme");
		regPet("Pet dagannoth prime", 12644, "dagannoth prime");
		regPet("Pet dagannoth rex", 12645, "dagannoth rex");
		regPet("Pet dark core", 12816, "corporeal beast");
		regPet("Pet general graardor", 12650, "general graardor");
		regPet("Pet k'ril tsutsaroth", 12652, "k'ril tsutsaroth");
		regPet("Pet kree'arra", 12649, "kree'arra");
		regPet("Pet zilyana", 12651, "commander zilyana");
		regPet("Pet kraken", 12655, "kraken");
		regPet("Pet smoke devil", 12648, "thermonuclear smoke devil");
		regPet("Pet snakeling", 12921, "zulrah");
		regPet("Prince black dragon", 12653, "king black dragon");
		regPet("Kalphite princess", 12647, "kalphite queen");
		regPet("Baby mole", 12646, "giant mole");
		regPet("Venenatis spiderling", 13177, "venenatis", "spindel");
		regPet("Callisto cub", 13178, "callisto", "artio");
		regPet("Vet'ion jr.", 13179, "vet'ion", "calvar'ion");
		regPet("Scorpia's offspring", 13181, "scorpia");
		regPet("Hellpuppy", 13247, "cerberus");
		regPet("Abyssal orphan", 13262, "abyssal sire");
		regPet("Tzrek-jad", 13225, "tztok-jad");
		regPet("Jal-nib-rek", 21291, "tzkal-zuk");
		regPet("Noon", 21748, "grotesque guardians", "dusk", "dawn");
		regPet("Midnight", 21750);
		regPet("Vorki", 21992, "vorkath");
		regPet("Ikkle hydra", 22746, "alchemical hydra");
		regPet("Sraracha", 23495, "sarachnis");
		regPet("Youngllef", 23757, "corrupted gauntlet", "the gauntlet", "corrupted hunllef", "crystalline hunllef");
		regPet("Smolcano", 23760, "zalcano");
		regPet("Little nightmare", 24491, "the nightmare", "phosani's nightmare", "nightmare");
		regPet("Tiny tempor", 25602, "tempoross");
		regPet("Nexling", 26348, "nex");
		regPet("Abyssal protector", 26901, "guardians of the rift");
		regPet("Muphin", 27590, "phantom muspah");
		regPet("Butch", 28248, "vardorvis");
		regPet("Lil'viathan", 28252, "the leviathan", "leviathan");
		regPet("Wisp", 28250, "the whisperer", "whisperer");
		regPet("Baron", 28246, "duke sucellus");
		regPet("Scurry", 28801, "scurrius");
		regPet("Smol heredit", 28960, "fortis colosseum", "sol heredit");
		regPet("Nid", 29836, "araxxor");
		regPet("Moxi", 30044, "amoxliatl");
		regPet("Huberte", 30152, "the hueycoatl", "hueycoatl");
		regPet("Skotos", 21273, "skotizo");
		regPet("Phoenix", 20693, "wintertodt");
		regPet("Bloodhound", 19730, "clue scroll (master)");
		regPet("Pet penance queen", 12703, "barbarian assault");
		regPet("Chompy chick", 13071, "chompy bird");
		regPet("Herbi", 21509, "herbiboar");
		regPet("Quetzin", 29225, "hunters' guild");
		// Skilling pets
		regSkillingPet("Beaver", 13322);
		regSkillingPet("Heron", 13320);
		regSkillingPet("Rock golem", 13321);
		regSkillingPet("Giant squirrel", 20659);
		regSkillingPet("Tangleroot", 20661);
		regSkillingPet("Rocky", 20663);
		regSkillingPet("Rift guardian", 20665);
		regSkillingPet("Baby chinchompa", 13323);
	}

	private static void regPet(String name, int itemId, String... sources)
	{
		PetInfo info = new PetInfo(name, itemId);
		PET_BY_NAME.put(name.toLowerCase(Locale.ROOT), info);
		for (String src : sources)
		{
			PET_BY_SOURCE.put(src.toLowerCase(Locale.ROOT), info);
		}
	}

	private static void regSkillingPet(String name, int itemId)
	{
		regPet(name, itemId);
		SKILLING_PET_NAMES.add(name.toLowerCase(Locale.ROOT));
	}

	public static boolean isSkillingPet(String petName)
	{
		return petName != null && SKILLING_PET_NAMES.contains(petName.trim().toLowerCase(Locale.ROOT));
	}

	public static PetInfo resolvePetByName(String petName)
	{
		if (petName == null || petName.isBlank())
		{
			return null;
		}
		return PET_BY_NAME.get(petName.trim().toLowerCase(Locale.ROOT));
	}

	public static PetInfo resolvePetBySource(String sourceName)
	{
		if (sourceName == null || sourceName.isBlank())
		{
			return null;
		}
		String low = sourceName.trim().toLowerCase(Locale.ROOT);
		PetInfo exact = PET_BY_SOURCE.get(low);
		if (exact != null)
		{
			return exact;
		}
		for (Map.Entry<String, PetInfo> e : PET_BY_SOURCE.entrySet())
		{
			if (low.contains(e.getKey()))
			{
				return e.getValue();
			}
		}
		return null;
	}

	public static boolean isKnownPetName(String itemName)
	{
		return resolvePetByName(itemName) != null;
	}

	private RareUntradeables()
	{
	}

	/**
	 * Curated OSRS rare untradeable drops (boss heads, raid kits/dust/transmogs,
	 * mutagens, champion scrolls, rare keys, defenders, and notable untradeable uniques).
	 * Common clutter like regular clue scrolls, totem pieces, ensouled heads, and brimstone keys
	 * are intentionally excluded by default (users can add anything via Custom Whitelist).
	 */
	private static final Map<String, List<String>> CURATED_GROUPS = buildCuratedGroups();
	private static final Set<String> CURATED_NAMES = buildCuratedNames();

	private static Set<String> buildCuratedNames()
	{
		Set<String> names = new HashSet<>(PET_BY_NAME.keySet());
		for (List<String> groupItems : CURATED_GROUPS.values())
		{
			for (String item : groupItems)
			{
				names.add(item.trim().toLowerCase(Locale.ROOT));
			}
		}
		return Collections.unmodifiableSet(names);
	}

	private static Map<String, List<String>> buildCuratedGroups()
	{
		Map<String, List<String>> m = new LinkedHashMap<>();
		m.put("Raid Kits, Dust & Uniques", Arrays.asList(
			"Metamorphic dust", "Twisted ancestral colour kit", "Sanguine dust",
			"Sanguine ornament kit", "Holy ornament kit", "Menaphite ornament kit",
			"Cursed phalanx", "Masori crafting kit", "Remnant of Akkha", "Remnant of Ba-Ba",
			"Remnant of Kephri", "Remnant of Zebak", "Ancient remnant", "Thread of Elidinis",
			"Breach of the scarab", "Eye of the corrupter", "Jewel of the sun",
			"Keris partisan of breaching", "Keris partisan of corruption", "Keris partisan of the sun",
			"Tablet of the dead", "Slepey tablet", "Parasitic egg"
		));
		m.put("DT2, Zulrah & Boss Parts", Arrays.asList(
			"Tanzanite mutagen", "Magma mutagen",
			"Siren's staff", "Executioner's axe head", "Eye of the duke", "Leviathan's lure",
			"Ancient quartz", "Blood quartz", "Ice quartz", "Shadow quartz", "Smoke quartz",
			"Scarred tablet", "Strangled tablet", "Sirenic tablet", "Frozen tablet",
			"Unsired", "Bludgeon axon", "Bludgeon claw", "Bludgeon spine"
		));
		m.put("Boss Heads & Trophies", Arrays.asList(
			"Abyssal head", "Kbd heads", "Kq head", "Kq head (tattered)",
			"Vorkath's head", "Alchemical hydra heads", "Basilisk head", "Cockatrice head",
			"Crawling hand", "Kurask head", "Big bass", "Big swordfish", "Big shark", "Golden tench"
		));
		m.put("Defenders, Keys & Progression", Arrays.asList(
			"Dragon defender", "Fish barrel", "Tackle box", "Big harpoonfish",
			"Abyssal needle", "Abyssal lantern", "Abyssal green dye", "Abyssal blue dye", "Abyssal red dye",
			"Fire cape", "Infernal cape", "Dizana's quiver", "Dizana's quiver (uncharged)",
			"Larran's key", "Dark claw"
		));
		m.put("Champion Scrolls", Arrays.asList(
			"Earth warrior champion scroll", "Ghoul champion scroll", "Giant champion scroll",
			"Goblin champion scroll", "Hobgoblin champion scroll", "Imp champion scroll",
			"Jogre champion scroll", "Lesser demon champion scroll", "Skeleton champion scroll",
			"Zombie champion scroll"
		));
		m.put("Boss Jars", Arrays.asList(
			"Jar of chemicals", "Jar of darkness", "Jar of dirt", "Jar of dreams",
			"Jar of eyes", "Jar of miasma", "Jar of sand", "Jar of smoke",
			"Jar of souls", "Jar of spirits", "Jar of stone", "Jar of swamp", "Jar of venom"
		));
		return Collections.unmodifiableMap(m);
	}

	public static Map<String, List<String>> getCuratedGroups()
	{
		return CURATED_GROUPS;
	}

	public static int getCuratedItemCount()
	{
		return CURATED_NAMES.size();
	}

	public static boolean isCuratedRareUntradeable(String itemName)
	{
		if (itemName == null || itemName.isEmpty())
		{
			return false;
		}
		String lower = itemName.trim().toLowerCase(Locale.ROOT);
		if (CURATED_NAMES.contains(lower))
		{
			return true;
		}
		return lower.endsWith(" champion scroll")
			|| lower.startsWith("jar of ")
			|| lower.contains("mutagen");
	}

	public static boolean isPetChatMessage(String cleanMessage)
	{
		if (cleanMessage == null)
		{
			return false;
		}
		String lower = cleanMessage.toLowerCase(Locale.ROOT);
		return lower.contains("you have a funny feeling like you're being followed")
			|| lower.contains("you feel something weird sneaking into your backpack")
			|| lower.contains("you have a funny feeling like you would have been followed");
	}

	public static Set<String> parseCustomList(String csv)
	{
		if (csv == null || csv.trim().isEmpty())
		{
			return Collections.emptySet();
		}
		return Arrays.stream(csv.split("[,\\r\\n]+"))
			.map(s -> s.trim().toLowerCase(Locale.ROOT))
			.filter(s -> !s.isEmpty())
			.collect(Collectors.toSet());
	}

	public static boolean matchesCustomRule(String normalizedRule, String lowerItemName, int itemId)
	{
		if (normalizedRule == null || normalizedRule.isEmpty())
		{
			return false;
		}
		if (itemId > 0 && normalizedRule.equals(String.valueOf(itemId)))
		{
			return true;
		}
		if (lowerItemName == null || lowerItemName.isEmpty())
		{
			return false;
		}
		if (normalizedRule.endsWith("*"))
		{
			String prefix = normalizedRule.substring(0, normalizedRule.length() - 1);
			return !prefix.isEmpty() && lowerItemName.startsWith(prefix);
		}
		return lowerItemName.equals(normalizedRule);
	}

	public static boolean matchesCustomList(String itemName, int itemId, Set<String> list)
	{
		if (list.isEmpty())
		{
			return false;
		}
		if (itemId > 0 && list.contains(String.valueOf(itemId)))
		{
			return true;
		}
		if (itemName == null)
		{
			return false;
		}
		String lower = itemName.trim().toLowerCase(Locale.ROOT);
		for (String entry : list)
		{
			if (matchesCustomRule(entry, lower, itemId))
			{
				return true;
			}
		}
		return false;
	}
}
