package com.tinybad.varrockherald;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Random;

/**
 * Curated OSRS Varrock Herald journalism copy pools with priority chain:
 * Boss/Raid specific (70% hit) -> Special state (Low KC spoon / High KC dry-break / Pet / Mythic / Double) -> General pool.
 * Also supplies rotating bottom tickers and NPC reporter quotes.
 */
public final class HeraldCopywriter
{
	private static final Random RNG = new Random();

	private static final List<String> GENERAL_POOL = Arrays.asList(
		"Local sources confirm {player} relieved {source} of a fresh {item}.",
		"GE clerks report sudden price jitters after {player}'s {item} drop.",
		"Reldo has logged {player}'s {item} into the Varrock Palace archives.",
		"Witnesses confirm {player} actually remembered to talk to Oziach first.",
		"Following a fierce skirmish, {source} surrendered {item} without appeal.",
		"Varrock Tax Office sends warm regards regarding {player}'s {value} windfall."
	);

	private static final List<String> SPOON_LOW_KC_POOL = Arrays.asList(
		"Clan chat erupts in salt after {player} spooned {item} at KC {kc}.",
		"King Roald launches urgent inquiry into {player}'s suspiciously low KC {kc}.",
		"Statisticians across Gielinor have resigned in protest over KC {kc}.",
		"Town Crier loses voice screaming \"UNDESERVED!\" outside Varrock Bank.",
		"\"It's always 50/50--you either get it or you don't,\" shrugs {player}."
	);

	private static final List<String> DRY_BREAK_HIGH_KC_POOL = Arrays.asList(
		"After {kc} grueling kills, {player}'s long sentence finally comes to an end.",
		"Parole granted at KC {kc}: {player} walks away from {source} with {item} in hand.",
		"Doctors confirm {player} may finally touch grass after KC {kc}.",
		"Local supply shops mourn the sudden drop in {player}'s potion orders."
	);

	private static final List<String> GRAND_JACKPOT_POOL = Arrays.asList(
		"A blinding purple beam was spotted as far south as Lumbridge Swamp.",
		"Wise Old Man reportedly eyeing {player}'s bank after today's {value} score.",
		"Grand Exchange trading halted briefly as {player} struts past the booths.",
		"Even Party Pete admits he cannot top {player}'s haul from {source}."
	);

	private static final List<String> PET_POOL = Arrays.asList(
		"Probita rushes from East Ardougne with pet insurance papers for {player}.",
		"Even Party Pete admits he cannot top {player}'s new companion from {source}.",
		"Witnesses confirm {player} just had a very funny feeling!"
	);

	private static final List<String> TICKERS = Arrays.asList(
		"GE TAX AT 2% • WISE OLD MAN STILL AT LARGE",
		"LUMBRIDGE: SUNNY • MORYTANIA: STILL SWAMPY",
		"VARROCK SQUARE: FREE ARMOUR TRIMMING SCAM ALERT",
		"FALADOR RIOT SCHEDULED AT WORLD 302 • BRING CANNONS",
		"DID YOU TALK TO OZIACH? EXPERTS REMAIN DIVIDED",
		"SANDWICH LADY DETAINED FOR AGGRESSIVE BAGUETTE USE",
		"THURGO SPOTTED HOARDING REDBERRY PIES IN PORT SARIM",
		"STRAY DOG STILL WAITING FOR A BONE IN VARROCK",
		"GE HERB PRICES STEADY • RANARR SEEDS IN HIGH DEMAND",
		"WARNING: DARK WIZARDS ACTIVE NEAR SOUTH VARROCK GATE",
		"BENNY: EXTRA COPIES 50 GP • NO REFUNDS ON DRY STREAKS",
		"KING ROALD: \"NO COMMENT ON TODAY'S ABSURD RNG\""
	);

	private static final List<String> GENERAL_NPC_QUOTES = Arrays.asList(
		"\"Read all about it!\" - Benny",
		"\"A fine addition to the logs.\" - The Collector",
		"\"Remember to bank that!\" - Wise Old Man",
		"\"Not bad for an adventurer.\" - Hans",
		"\"My condolences to the boss.\" - Grim Reaper",
		"\"50/50, mathematically speaking.\" - Reldo"
	);

	private static final List<String> TRADEABLE_ONLY_NPC_QUOTES = Arrays.asList(
		"\"Gz! Split I tb'd.\" - Varrock Guard",
		"\"That'll cover the GE tax.\" - GE Clerk"
	);

	private static final List<String> PET_NPC_QUOTES = Arrays.asList(
		"\"Auto-insured, don't worry!\" - Probita",
		"\"What a lovely little follower!\" - Gertrude"
	);

	private static final List<String> WILDERNESS_GENERAL_POOL = Arrays.asList(
		"Ferox Enclave scouts confirm {player} seized {item} deep in the Wilderness.",
		"Keep that seed pod ready: {player} just pocketed {value} from {source}!",
		"Bounty board updated after {player} relieved {source} of {item}.",
		"Witnesses advise {player} to sprint straight south with that {item}."
	);

	private static final List<String> WILDERNESS_TICKERS = Arrays.asList(
		"FEROX ENCLAVE NOTICE • BANK YOUR LOOT IMMEDIATELY",
		"WILDERNESS DITCH BULLETIN • WATCH FOR TBERS & FREEZES",
		"EMBLEM TRADER: \"NO REFUNDS IF YOU GET SMITED\"",
		"BOUNTY BOARD ALERT • ROYAL SEED POD RECOMMENDED",
		"MAGE ARENA FORECAST: TELEBLOCKED WITH A CHANCE OF CLAWS",
		"CHAOS ALTAR WARNING • KEEP PROTECT ITEM ON AT ALL TIMES"
	);

	private static final List<String> WILDERNESS_NPC_QUOTES = Arrays.asList(
		"\"Bank that before a clan logs in!\" - Emblem Trader",
		"\"High risk, high reward.\" - Mandrith",
		"\"Do not forget Protect Item!\" - Krystilia",
		"\"I'll hold your lost gear if it goes south.\" - Perdu"
	);

	private HeraldCopywriter()
	{
	}

	public static String pickLeadCopy(
		String player,
		String source,
		String item,
		String valueText,
		int kc,
		int rateDenominator,
		DropTier tier,
		boolean isPet,
		boolean isDouble
	)
	{
		return pickLeadCopy(player, source, item, valueText, kc, rateDenominator, tier, isPet, isDouble, false);
	}

	public static String pickLeadCopy(
		String player,
		String source,
		String item,
		String valueText,
		int kc,
		int rateDenominator,
		DropTier tier,
		boolean isPet,
		boolean isDouble,
		boolean wilderness
	)
	{
		// 1. Boss / Raid specific Easter-egg pool (70% priority hit when matched!)
		List<String> bossLines = matchBossPool(source);
		if (bossLines != null && !bossLines.isEmpty() && RNG.nextDouble() < 0.70)
		{
			String chosen = pickTemplateRespectingContext(bossLines, kc, valueText);
			if (chosen != null)
			{
				return fill(chosen, player, source, item, valueText, kc);
			}
		}

		// 2. Special state pool: Low KC Spoon -> High KC Dry-Break -> Pet -> Grand Jackpot (Mythic / Double)
		boolean isSpoon = kc > 0
			&& ((rateDenominator >= 100 && kc <= rateDenominator / 5)
				|| (kc <= 50 && (rateDenominator <= 0 || rateDenominator >= kc * 3)));
		boolean isDryBreak = kc >= 1000 || (kc > 0 && rateDenominator >= 200 && kc >= rateDenominator * 2);

		if (isSpoon)
		{
			return fill(pickTemplateRespectingContext(SPOON_LOW_KC_POOL, kc, valueText), player, source, item, valueText, kc);
		}
		if (isDryBreak)
		{
			return fill(pickTemplateRespectingContext(DRY_BREAK_HIGH_KC_POOL, kc, valueText), player, source, item, valueText, kc);
		}
		if (isPet)
		{
			return fill(pickTemplateRespectingContext(PET_POOL, kc, valueText), player, source, item, valueText, kc);
		}
		if (isDouble || tier == DropTier.MYTHIC || tier == DropTier.LEGENDARY)
		{
			return fill(pickTemplateRespectingContext(GRAND_JACKPOT_POOL, kc, valueText), player, source, item, valueText, kc);
		}

		// 3. General pool fallback (Wilderness bounty dispatch when inside the Wilderness)
		List<String> fallbackPool = wilderness ? WILDERNESS_GENERAL_POOL : GENERAL_POOL;
		return fill(pickTemplateRespectingContext(fallbackPool, kc, valueText), player, source, item, valueText, kc);
	}

	public static String pickTicker()
	{
		return pickRandom(TICKERS);
	}

	public static String pickWildernessTicker()
	{
		return pickRandom(WILDERNESS_TICKERS);
	}

	public static String pickNpcQuote()
	{
		return pickNpcQuote(true, false);
	}

	public static String pickNpcQuote(boolean tradeable, boolean isPet)
	{
		java.util.List<String> pool = new java.util.ArrayList<>(GENERAL_NPC_QUOTES);
		if (isPet)
		{
			pool.remove("\"Remember to bank that!\" - Wise Old Man");
			pool.addAll(PET_NPC_QUOTES);
		}
		else if (tradeable)
		{
			pool.addAll(TRADEABLE_ONLY_NPC_QUOTES);
		}
		return pickRandom(pool);
	}

	public static String pickWildernessNpcQuote(boolean tradeable, boolean isPet)
	{
		if (isPet)
		{
			return pickRandom(PET_NPC_QUOTES);
		}
		java.util.List<String> pool = new java.util.ArrayList<>(WILDERNESS_NPC_QUOTES);
		if (tradeable)
		{
			pool.add("\"Gz! Now tele out!\" - Ferox Guard");
		}
		return pickRandom(pool);
	}

	private static List<String> matchBossPool(String source)
	{
		if (source == null || source.isBlank())
		{
			return null;
		}
		String s = source.toLowerCase(Locale.ROOT);
		if (s.contains("chambers of xeric") || s.contains("great olm"))
		{
			return Arrays.asList(
				"Great Olm reportedly flipped the table after dropping {item} at KC {kc}.",
				"Mount Quidamortem trembles as a glorious purple light pierces the cavern."
			);
		}
		if (s.contains("theatre of blood") || s.contains("verzik"))
		{
			return Arrays.asList(
				"Lady Verzik refuses post-match interview after surrendering {item}.",
				"Morytania vampyres baffled as {player} walks out alive with {item}."
			);
		}
		if (s.contains("tombs of amascut"))
		{
			return Arrays.asList(
				"Osmumten approves: {player} raided the purple sarcophagus at KC {kc}.",
				"Kharidian Desert sands part for {player}'s gleaming new {item}."
			);
		}
		if (s.contains("gauntlet") || s.contains("hunllef"))
		{
			return Arrays.asList(
				"RED PRISON BREAK! Hunllef loses custody of {player} at KC {kc}.",
				"Prifddinas wardens revoke {player}'s Red Prison wristband after KC {kc}."
			);
		}
		if (s.contains("graardor"))
		{
			return List.of("Graardor's three bodyguards still swinging as {player} flees with {item}.");
		}
		if (s.contains("zilyana"))
		{
			return List.of("Zilyana shouts \"Saradomin!\" while {player} calmly pockets {item}.");
		}
		if (s.contains("kree'arra") || s.contains("k'ril"))
		{
			return List.of("God Wars Dungeon truce broken after {player} looted {item} at KC {kc}.");
		}
		if (s.equals("nex") || s.contains("nex "))
		{
			return List.of("Ancient Prison quarantine lifted briefly to deliver {player}'s {item}.");
		}
		if (s.contains("zulrah"))
		{
			return List.of("The Profit Snek pays out once more! Zul-Andra priests in disbelief.");
		}
		if (s.contains("vorkath"))
		{
			return List.of("Ungael's undead dragon coughs up {item} between acid walks.");
		}
		if (s.contains("demonic gorilla"))
		{
			return List.of("After endless prayer flicks, Glough's gorillas finally drop {item}.");
		}
		if (s.contains("tormented demon"))
		{
			return List.of("Guthix's temple echoes with joy as {player} claims {item} at KC {kc}.");
		}
		if (s.contains("cerberus"))
		{
			return List.of("Hellhound ghosts drained 40 prayer pots, yet {player} leaves with {item}.");
		}
		if (s.contains("hydra"))
		{
			return List.of("Counting to three finally paid off: Konar congratulates {player}.");
		}
		if (s.contains("araxxor"))
		{
			return List.of("Darkmeyer exterminators applaud {player}'s {item} pull from Araxxor.");
		}
		if (s.contains("vardorvis"))
		{
			return List.of("Dodged four flying axes and walked away with {item} at KC {kc}.");
		}
		if (s.contains("duke sucellus"))
		{
			return List.of("All that mushroom prep paid off--Duke Sucellus yields {item}!");
		}
		if (s.contains("whisperer"))
		{
			return List.of("Sanity barely intact, {player} surfaces from Lassar with {item}.");
		}
		if (s.contains("leviathan"))
		{
			return List.of("Zero prayer orbs missed as {player} reels in {item} at KC {kc}.");
		}
		if (s.contains("lizardman shaman"))
		{
			return List.of("Molch swamp celebrates as {player} finally ends the shaman grind.");
		}
		if (s.contains("corporeal beast"))
		{
			return List.of("Spec-tabbing to POH 500 times was worth it for {item} at KC {kc}.");
		}
		if (s.contains("barrows") || s.contains("moons of peril") || s.contains("lunar chest"))
		{
			return List.of("Ancient chest creaks open--{player} walks away richer by {value}.");
		}
		if (s.contains("wintertodt"))
		{
			return List.of("East brazier cheers! Still no consensus on \"Why fletch?\" at KC {kc}.");
		}
		if (s.contains("spindel") || s.contains("venenatis"))
		{
			return Arrays.asList(
				"Silkwebs dodged and PKers outrun--{player} escapes the spider lair with {item}!",
				"Deep Wilderness arachnids surrender {item} to {player} at KC {kc}."
			);
		}
		if (s.contains("calvar'ion") || s.contains("vet'ion"))
		{
			return Arrays.asList(
				"Lightning dodged, hellhounds silenced: {player} claims {item} at KC {kc}!",
				"Undead warlord falls as {player} sprints south clutching {item}."
			);
		}
		if (s.contains("artio") || s.contains("callisto"))
		{
			return Arrays.asList(
				"Bear traps avoided and {item} secured--{player} heads straight for Ferox!",
				"Wilderness scouts spot {player} hauling {item} out of the bear den at KC {kc}."
			);
		}
		if (s.contains("revenant"))
		{
			return Arrays.asList(
				"Revenant Caves erupt in panic as {player} teleports out with {item}!",
				"Ghostly looters outmaneuvered: {player} scores {value} in the caves."
			);
		}
		if (s.contains("scorpia") || s.contains("chaos elemental") || s.contains("chaos fanatic") || s.contains("crazy archaeologist"))
		{
			return List.of("Deep Wildy gamble pays off! {player} bags {item} from {source} at KC {kc}.");
		}
		if (s.contains("clue scroll") || s.contains("casket"))
		{
			return List.of("Uri nods approvingly before vanishing in a puff of smoke.");
		}
		return null;
	}

	private static String pickTemplateRespectingContext(List<String> lines, int kc, String valueText)
	{
		boolean hasValue = valueText != null && !valueText.isBlank();
		java.util.List<String> eligible = new java.util.ArrayList<>();
		for (String line : lines)
		{
			boolean isMarketLine = line.contains("GE clerks") || line.contains("Grand Exchange") || line.contains("Tax Office");
			if ((kc > 0 || !line.contains("{kc}"))
				&& (hasValue || (!line.contains("{value}") && !isMarketLine)))
			{
				eligible.add(line);
			}
		}
		if (!eligible.isEmpty())
		{
			return pickRandom(eligible);
		}
		String chosen = pickRandom(lines);
		if (kc <= 0)
		{
			chosen = chosen.replace(" at KC {kc}", "").replace(" after KC {kc}", "");
		}
		if (!hasValue)
		{
			chosen = chosen.replace("{value}", "priceless");
		}
		return chosen;
	}

	private static String pickRandom(List<String> list)
	{
		return list.get(RNG.nextInt(list.size()));
	}

	private static String fill(String tpl, String player, String source, String item, String valueText, int kc)
	{
		String kcStr = kc > 0 ? String.format(Locale.US, "%,d", kc) : "?";
		String safeVal = (valueText != null && !valueText.isBlank()) ? valueText : "priceless";
		return tpl
			.replace("{player}", player)
			.replace("{source}", source)
			.replace("{item}", item)
			.replace("{value}", safeVal)
			.replace("{kc}", kcStr);
	}
}
