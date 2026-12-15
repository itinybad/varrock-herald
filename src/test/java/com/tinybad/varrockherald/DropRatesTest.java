package com.tinybad.varrockherald;

import com.google.gson.Gson;
import java.awt.Rectangle;
import java.util.List;
import net.runelite.api.HitsplatID;
import org.junit.Assert;
import org.junit.BeforeClass;
import org.junit.Test;

public class DropRatesTest
{
	@BeforeClass
	public static void loadDropRates()
	{
		DropRates.ensureLoaded(new Gson());
	}

	@Test
	public void testWikiAndCuratedDropRates()
	{
		assertRate("Abyssal demon", "Abyssal whip", "1/512");
		assertRate("Skeletal Wyvern", "Dragon platelegs", "1/512");
		assertRate("Clue Scroll (Hard)", "Robin Hood hat", "1/1,625");
		assertRate("General Graardor", "Bandos chestplate", "1/381");
		assertRate("Alchemical Hydra", "Hydra's claw", "1/1,001");
		assertRate("Chambers of Xeric", "Twisted bow", "~1/1,035");
		assertRate("Tombs of Amascut", "Tumeken's shadow (uncharged)", "1/24 purple");
		assertRate("Vorkath", "Vorki", "1/3,000");
		assertRate("Gargoyle", "Granite maul", "1/256");
		assertRate("Cave horror", "Black mask (10)", "1/512");
		assertRate("Abyssal Sire", "Abyssal orphan", "1/2,560");
	}

	@Test
	public void testPetResolutionBySourceAndName()
	{
		RareUntradeables.PetInfo vorki = RareUntradeables.resolvePetBySource("Vorkath");
		Assert.assertNotNull(vorki);
		Assert.assertEquals("Vorki", vorki.getName());
		Assert.assertEquals(21992, vorki.getItemId());

		RareUntradeables.PetInfo heron = RareUntradeables.resolvePetByName("Heron");
		Assert.assertNotNull(heron);
		Assert.assertEquals(13320, heron.getItemId());

		Assert.assertNotNull(RareUntradeables.resolvePetByName("Midnight"));
		Assert.assertNotNull(RareUntradeables.resolvePetByName("Huberte"));
		Assert.assertTrue(RareUntradeables.isCuratedRareUntradeable("Huberte"));
	}

	@Test
	public void testCopywriterValueAndSpoonGuards()
	{
		for (int i = 0; i < 40; i++)
		{
			String copy = HeraldCopywriter.pickLeadCopy(
				"T1nyBad", "Abyssal Sire", "Unsired", "", 200, 100, DropTier.PET_UNTRADEABLE, false, false
			);
			Assert.assertFalse("Should not contain 0 GP: " + copy, copy.contains("0 GP"));
			Assert.assertFalse("Should not contain RARE UNTRADEABLE: " + copy, copy.contains("RARE UNTRADEABLE"));
		}
		for (int i = 0; i < 30; i++)
		{
			String barrowsCopy = HeraldCopywriter.pickLeadCopy(
				"T1nyBad", "Unknown Boss", "Dharok's platebody", "850K GP", 45, 15, DropTier.RARE, false, false
			);
			Assert.assertFalse("KC 45 on 1/15 drop should not trigger spoon copy: " + barrowsCopy,
				barrowsCopy.contains("UNDESERVED") || barrowsCopy.contains("spooned"));
		}
	}

	@Test
	public void testClogNotificationItemExtraction()
	{
		Assert.assertEquals("Abyssal whip",
			VarrockHeraldPlugin.extractClogNotificationItemName("New item:<br><br><col=ffffff>Abyssal whip</col>"));
		Assert.assertEquals("Twisted bow",
			VarrockHeraldPlugin.extractClogNotificationItemName("New item: <col=ff9040>Twisted\u00A0bow</col>"));
		Assert.assertNull(
			VarrockHeraldPlugin.extractClogNotificationItemName("You have reached the Iron Collection Log rank!"));
		Assert.assertNull(
			VarrockHeraldPlugin.extractClogNotificationItemName(""));
	}

	@Test
	public void testMinigameSourceNormalizationAndCuratedFilters()
	{
		Assert.assertEquals("wintertodt", DropRates.normalizeSource("Reward cart (Wintertodt)"));
		Assert.assertEquals("wintertodt", DropRates.normalizeSource("Supply crate (Wintertodt)"));
		Assert.assertEquals("tempoross", DropRates.normalizeSource("Reward pool (Tempoross)"));
		Assert.assertEquals("guardians of the rift", DropRates.normalizeSource("Rewards Guardian"));

		Assert.assertTrue(RareUntradeables.isSkillingPet("Beaver"));
		Assert.assertTrue(RareUntradeables.isSkillingPet("Heron"));
		Assert.assertFalse(RareUntradeables.isSkillingPet("Vorki"));

		// Raid untradeable ornament kits remain curated, while cheap tradeable clue ornament kits & high-value GE tradeables do not
		Assert.assertTrue(RareUntradeables.isCuratedRareUntradeable("Sanguine ornament kit"));
		Assert.assertTrue(RareUntradeables.isCuratedRareUntradeable("Holy ornament kit"));
		Assert.assertFalse(RareUntradeables.isCuratedRareUntradeable("Dragon legs/skirt ornament kit"));
		Assert.assertFalse(RareUntradeables.isCuratedRareUntradeable("Avernic defender hilt"));
	}

	@Test
	public void testUntradeableAndPetQuoteFilteringAndMastheadDate()
	{
		for (int i = 0; i < 60; i++)
		{
			String petQuote = HeraldCopywriter.pickNpcQuote(false, true);
			Assert.assertFalse("Pet quote should not mention GE tax: " + petQuote, petQuote.contains("GE tax"));
			Assert.assertFalse("Pet quote should not mention split: " + petQuote, petQuote.contains("Split"));
			Assert.assertFalse("Pet quote should not tell player to bank pet: " + petQuote, petQuote.contains("bank that"));

			String untradeQuote = HeraldCopywriter.pickNpcQuote(false, false);
			Assert.assertFalse("Untradeable quote should not mention GE tax: " + untradeQuote, untradeQuote.contains("GE tax"));
			Assert.assertFalse("Untradeable quote should not mention split: " + untradeQuote, untradeQuote.contains("Split"));

			String untradeCopy = HeraldCopywriter.pickLeadCopy(
				"T1nyBad", "Abyssal Demon", "Abyssal head", "", 1500, 6000, DropTier.PET_UNTRADEABLE, false, false
			);
			Assert.assertFalse("Should not contain awkward 'leaves Abyssal Demon': " + untradeCopy,
				untradeCopy.contains("leaves Abyssal Demon"));
			Assert.assertFalse("Untradeable copy should not mention GE clerks: " + untradeCopy,
				untradeCopy.contains("GE clerks"));
		}

		Assert.assertNull(VarrockHeraldOverlay.formatMastheadDate(1796654400000L, VarrockHeraldConfig.MastheadDateFormat.OFF));
		String utc = VarrockHeraldOverlay.formatMastheadDate(1796654400000L, VarrockHeraldConfig.MastheadDateFormat.UTC_DATE_TIME);
		Assert.assertNotNull(utc);
		Assert.assertTrue("UTC format should end with UTC: " + utc, utc.endsWith("UTC"));
	}

	@Test
	public void testDamageHitsplatFiltering()
	{
		Assert.assertTrue(VarrockHeraldPlugin.isDamageHitsplat(HitsplatID.DAMAGE_ME, 12));
		Assert.assertTrue(VarrockHeraldPlugin.isDamageHitsplat(HitsplatID.POISON, 4));
		Assert.assertTrue(VarrockHeraldPlugin.isDamageHitsplat(HitsplatID.VENOM, 8));
		Assert.assertTrue(VarrockHeraldPlugin.isDamageHitsplat(HitsplatID.BURN, 2));

		// Ignore 0-damage hits, blocks, and healing/restore splats
		Assert.assertFalse(VarrockHeraldPlugin.isDamageHitsplat(HitsplatID.DAMAGE_ME, 0));
		Assert.assertFalse(VarrockHeraldPlugin.isDamageHitsplat(HitsplatID.BLOCK_ME, 0));
		Assert.assertFalse(VarrockHeraldPlugin.isDamageHitsplat(HitsplatID.BLOCK_ME, 5));
		Assert.assertFalse(VarrockHeraldPlugin.isDamageHitsplat(HitsplatID.HEAL, 20));
		Assert.assertFalse(VarrockHeraldPlugin.isDamageHitsplat(HitsplatID.SANITY_RESTORE, 10));
	}

	@Test
	public void testWildernessPlacementAndChatboxLayout()
	{
		Assert.assertEquals(
			VarrockHeraldOverlay.Placement.TOP_CENTER,
			VarrockHeraldPlugin.resolveOverlayPlacement(false, VarrockHeraldConfig.WildernessMode.ABOVE_CHATBOX)
		);
		Assert.assertEquals(
			VarrockHeraldOverlay.Placement.ABOVE_CHATBOX,
			VarrockHeraldPlugin.resolveOverlayPlacement(true, VarrockHeraldConfig.WildernessMode.ABOVE_CHATBOX)
		);
		Assert.assertEquals(
			VarrockHeraldOverlay.Placement.OVER_CHATBOX,
			VarrockHeraldPlugin.resolveOverlayPlacement(true, VarrockHeraldConfig.WildernessMode.OVER_CHATBOX)
		);
		Assert.assertEquals(
			VarrockHeraldOverlay.Placement.TOP_CENTER,
			VarrockHeraldPlugin.resolveOverlayPlacement(true, VarrockHeraldConfig.WildernessMode.NORMAL)
		);

		// Resizable 1280x800 with open chatbox at bottom-left
		Rectangle chatArea = new Rectangle(0, 635, 519, 142);
		Rectangle chatControls = new Rectangle(0, 777, 519, 23);

		VarrockHeraldOverlay.LayoutBox above = VarrockHeraldOverlay.computeLayout(
			VarrockHeraldOverlay.Placement.ABOVE_CHATBOX, 458, 226, 1.0, 44, 1280, 800, 1280, 800, chatArea, chatControls
		);
		Assert.assertTrue(above.compactWilderness);
		Assert.assertTrue(above.queueAbove);
		Assert.assertEquals("Above Chatbox should preserve 100% native clarity when viewport has room", 1.0, above.scale, 0.001);
		Assert.assertTrue("Above Chatbox bottom edge should stay above chatbox top (635)", above.cy + (226 * above.scale) / 2.0 <= 630.0);
		Assert.assertTrue("Above Chatbox should stay on the left side", above.cx < 400);

		VarrockHeraldOverlay.LayoutBox over = VarrockHeraldOverlay.computeLayout(
			VarrockHeraldOverlay.Placement.OVER_CHATBOX, 458, 226, 1.0, 44, 1280, 800, 1280, 800, chatArea, chatControls
		);
		Assert.assertTrue(over.compactWilderness);
		Assert.assertEquals(259, over.cx);
		Assert.assertEquals(706, over.cy);

		// Collapsed chatbox fallback (chatArea null, controls bar visible)
		VarrockHeraldOverlay.LayoutBox collapsed = VarrockHeraldOverlay.computeLayout(
			VarrockHeraldOverlay.Placement.OVER_CHATBOX, 458, 226, 1.0, 44, 1280, 800, 1280, 800, null, chatControls
		);
		Assert.assertTrue(collapsed.compactWilderness);
		Assert.assertTrue("Collapsed chatbox fallback should sit above controls bar", collapsed.cy + (226 * collapsed.scale) / 2.0 <= 772.0);
	}

	@Test
	public void testDoubleEditionBatchPlanning()
	{
		VarrockHeraldPlugin.PendingDrop rare100kA = pending("Vorkath", "Battlestaff", 110_000L, DropTier.RARE, false, false);
		VarrockHeraldPlugin.PendingDrop rare100kB = pending("Vorkath", "Dragon bolts (unf)", 160_000L, DropTier.RARE, false, false);
		VarrockHeraldPlugin.PendingDrop wishList0gp = pending("Vorkath", "Clue scroll (elite)", 0L, DropTier.RARE, false, true);
		VarrockHeraldPlugin.PendingDrop epic2m = pending("Chambers of Xeric", "Dexterous prayer scroll", 2_000_000L, DropTier.EPIC, false, false);
		VarrockHeraldPlugin.PendingDrop epic3m = pending("Barrows", "Ahrim's robetop", 3_000_000L, DropTier.EPIC, false, false);
		VarrockHeraldPlugin.PendingDrop epic1m = pending("Barrows", "Karil's leathertop", 1_500_000L, DropTier.EPIC, false, false);
		VarrockHeraldPlugin.PendingDrop legendary15m = pending("Chambers of Xeric", "Dragon hunter crossbow", 15_000_000L, DropTier.LEGENDARY, false, false);
		VarrockHeraldPlugin.PendingDrop legendary30m = pending("General Graardor", "Bandos chestplate", 30_000_000L, DropTier.LEGENDARY, false, false);
		VarrockHeraldPlugin.PendingDrop mythic1b = pending("Chambers of Xeric", "Twisted bow", 1_000_000_000L, DropTier.MYTHIC, false, false);
		VarrockHeraldPlugin.PendingDrop petOlmlet = pending("Chambers of Xeric", "Olmlet", 0L, DropTier.PET_UNTRADEABLE, true, false);
		VarrockHeraldPlugin.PendingDrop relicHa = pending("Vorkath", "Vorkath's head", 30_000L, DropTier.PET_UNTRADEABLE, false, false);

		// Null, empty, and single-item batches
		Assert.assertTrue(VarrockHeraldPlugin.planBatchEditions(null, VarrockHeraldConfig.DoubleEditionMinTier.LEGENDARY).isEmpty());
		Assert.assertTrue(VarrockHeraldPlugin.planBatchEditions(List.of(), VarrockHeraldConfig.DoubleEditionMinTier.LEGENDARY).isEmpty());
		List<List<VarrockHeraldPlugin.PendingDrop>> single = VarrockHeraldPlugin.planBatchEditions(
			List.of(rare100kA),
			VarrockHeraldConfig.DoubleEditionMinTier.LEGENDARY
		);
		Assert.assertEquals(1, single.size());
		Assert.assertEquals(1, single.get(0).size());

		// Two 100k Rare drops under EPIC or LEGENDARY threshold -> single best Rare drop (no Double, no second popup)
		List<List<VarrockHeraldPlugin.PendingDrop>> twoRares = VarrockHeraldPlugin.planBatchEditions(
			List.of(rare100kA, rare100kB),
			VarrockHeraldConfig.DoubleEditionMinTier.EPIC
		);
		Assert.assertEquals(1, twoRares.size());
		Assert.assertEquals(1, twoRares.get(0).size());
		Assert.assertEquals("Dragon bolts (unf)", twoRares.get(0).get(0).drop.getItemName());

		// Explicit 0 GP Wish List item wins same-tier tie over 160k ordinary Rare side loot
		List<List<VarrockHeraldPlugin.PendingDrop>> wishVsSideLoot = VarrockHeraldPlugin.planBatchEditions(
			List.of(rare100kB, wishList0gp),
			VarrockHeraldConfig.DoubleEditionMinTier.LEGENDARY
		);
		Assert.assertEquals(1, wishVsSideLoot.size());
		Assert.assertEquals(1, wishVsSideLoot.get(0).size());
		Assert.assertEquals("Clue scroll (elite)", wishVsSideLoot.get(0).get(0).drop.getItemName());

		// 1B Mythic + two 100k Rare drops -> single Mythic drop only
		List<List<VarrockHeraldPlugin.PendingDrop>> mythicPlusTwoRares = VarrockHeraldPlugin.planBatchEditions(
			List.of(rare100kA, mythic1b, rare100kB),
			VarrockHeraldConfig.DoubleEditionMinTier.LEGENDARY
		);
		Assert.assertEquals(1, mythicPlusTwoRares.size());
		Assert.assertEquals(1, mythicPlusTwoRares.get(0).size());
		Assert.assertEquals("Twisted bow", mythicPlusTwoRares.get(0).get(0).drop.getItemName());

		// Pet + 100k Rare drop -> pure Pet single edition (not hijacked by 100k side loot)
		List<List<VarrockHeraldPlugin.PendingDrop>> petPlusRare = VarrockHeraldPlugin.planBatchEditions(
			List.of(rare100kB, petOlmlet),
			VarrockHeraldConfig.DoubleEditionMinTier.LEGENDARY
		);
		Assert.assertEquals(1, petPlusRare.size());
		Assert.assertEquals(1, petPlusRare.get(0).size());
		Assert.assertEquals("Olmlet", petPlusRare.get(0).get(0).drop.getItemName());

		// Pet (0 GP) beats non-pet Rare Untradeable (HA > 0 GP) as Double lead
		List<List<VarrockHeraldPlugin.PendingDrop>> petPlusRelic = VarrockHeraldPlugin.planBatchEditions(
			List.of(relicHa, petOlmlet),
			VarrockHeraldConfig.DoubleEditionMinTier.LEGENDARY
		);
		Assert.assertEquals(1, petPlusRelic.size());
		Assert.assertEquals(2, petPlusRelic.get(0).size());
		Assert.assertEquals("Olmlet", petPlusRelic.get(0).get(0).drop.getItemName());
		Assert.assertEquals("Vorkath's head", petPlusRelic.get(0).get(1).drop.getItemName());

		// Default LEGENDARY min tier: 1B + 2M -> single 1B only; 1B + 15M + 100k -> Double (1B + 15M), 100k ignored
		List<List<VarrockHeraldPlugin.PendingDrop>> defaultLegendMythicEpic = VarrockHeraldPlugin.planBatchEditions(
			List.of(epic2m, mythic1b),
			null
		);
		Assert.assertEquals(1, defaultLegendMythicEpic.size());
		Assert.assertEquals(1, defaultLegendMythicEpic.get(0).size());
		Assert.assertEquals("Twisted bow", defaultLegendMythicEpic.get(0).get(0).drop.getItemName());

		List<List<VarrockHeraldPlugin.PendingDrop>> defaultLegendMythicLegend = VarrockHeraldPlugin.planBatchEditions(
			List.of(legendary15m, mythic1b, rare100kA),
			VarrockHeraldConfig.DoubleEditionMinTier.LEGENDARY
		);
		Assert.assertEquals(1, defaultLegendMythicLegend.size());
		Assert.assertEquals(2, defaultLegendMythicLegend.get(0).size());
		Assert.assertEquals("Twisted bow", defaultLegendMythicLegend.get(0).get(0).drop.getItemName());
		Assert.assertEquals("Dragon hunter crossbow", defaultLegendMythicLegend.get(0).get(1).drop.getItemName());

		// EPIC min tier: 1B + 2M + 100k -> 1 Double (1B + 2M), trailing 100k ignored
		List<List<VarrockHeraldPlugin.PendingDrop>> mythicEpicRare = VarrockHeraldPlugin.planBatchEditions(
			List.of(rare100kA, epic2m, mythic1b),
			VarrockHeraldConfig.DoubleEditionMinTier.EPIC
		);
		Assert.assertEquals(1, mythicEpicRare.size());
		Assert.assertEquals(2, mythicEpicRare.get(0).size());
		Assert.assertEquals("Twisted bow", mythicEpicRare.get(0).get(0).drop.getItemName());
		Assert.assertEquals("Dexterous prayer scroll", mythicEpicRare.get(0).get(1).drop.getItemName());

		// MYTHIC min tier: 1B + 15M -> single 1B only; 1B + Olmlet -> Double (1B lead, Olmlet second)
		List<List<VarrockHeraldPlugin.PendingDrop>> mythicOnlyRejectsLegend = VarrockHeraldPlugin.planBatchEditions(
			List.of(legendary15m, mythic1b),
			VarrockHeraldConfig.DoubleEditionMinTier.MYTHIC
		);
		Assert.assertEquals(1, mythicOnlyRejectsLegend.size());
		Assert.assertEquals(1, mythicOnlyRejectsLegend.get(0).size());
		Assert.assertEquals("Twisted bow", mythicOnlyRejectsLegend.get(0).get(0).drop.getItemName());

		List<List<VarrockHeraldPlugin.PendingDrop>> mythicPlusPet = VarrockHeraldPlugin.planBatchEditions(
			List.of(petOlmlet, mythic1b),
			VarrockHeraldConfig.DoubleEditionMinTier.MYTHIC
		);
		Assert.assertEquals(1, mythicPlusPet.size());
		Assert.assertEquals(2, mythicPlusPet.get(0).size());
		Assert.assertEquals("Twisted bow", mythicPlusPet.get(0).get(0).drop.getItemName());
		Assert.assertEquals("Olmlet", mythicPlusPet.get(0).get(1).drop.getItemName());

		// Genuine triple Epic+ chest under EPIC min tier -> 1 Double (top 2) + 1 Single (3rd Epic)
		List<List<VarrockHeraldPlugin.PendingDrop>> tripleEpic = VarrockHeraldPlugin.planBatchEditions(
			List.of(epic1m, epic3m, epic2m),
			VarrockHeraldConfig.DoubleEditionMinTier.EPIC
		);
		Assert.assertEquals(2, tripleEpic.size());
		Assert.assertEquals(2, tripleEpic.get(0).size());
		Assert.assertEquals("Ahrim's robetop", tripleEpic.get(0).get(0).drop.getItemName());
		Assert.assertEquals("Dexterous prayer scroll", tripleEpic.get(0).get(1).drop.getItemName());
		Assert.assertEquals(1, tripleEpic.get(1).size());
		Assert.assertEquals("Karil's leathertop", tripleEpic.get(1).get(0).drop.getItemName());

		// Opt-in RARE min tier: two 100k drops combine into Double
		List<List<VarrockHeraldPlugin.PendingDrop>> optInRare = VarrockHeraldPlugin.planBatchEditions(
			List.of(rare100kA, rare100kB),
			VarrockHeraldConfig.DoubleEditionMinTier.RARE
		);
		Assert.assertEquals(1, optInRare.size());
		Assert.assertEquals(2, optInRare.get(0).size());

		// OFF mode: preserves simultaneous Legendary+/Mythic/Pet as separate single editions; ignores extra Rare/Epic
		List<List<VarrockHeraldPlugin.PendingDrop>> offMythicLegendPet = VarrockHeraldPlugin.planBatchEditions(
			List.of(rare100kA, legendary30m, petOlmlet, mythic1b),
			VarrockHeraldConfig.DoubleEditionMinTier.OFF
		);
		Assert.assertEquals(3, offMythicLegendPet.size());
		Assert.assertEquals("Twisted bow", offMythicLegendPet.get(0).get(0).drop.getItemName());
		Assert.assertEquals("Olmlet", offMythicLegendPet.get(1).get(0).drop.getItemName());
		Assert.assertEquals("Bandos chestplate", offMythicLegendPet.get(2).get(0).drop.getItemName());

		List<List<VarrockHeraldPlugin.PendingDrop>> offTwoRares = VarrockHeraldPlugin.planBatchEditions(
			List.of(rare100kA, rare100kB),
			VarrockHeraldConfig.DoubleEditionMinTier.OFF
		);
		Assert.assertEquals(1, offTwoRares.size());
		Assert.assertEquals(1, offTwoRares.get(0).size());
		Assert.assertEquals("Dragon bolts (unf)", offTwoRares.get(0).get(0).drop.getItemName());
	}

	@Test
	public void testKillCountTrackerAndScreenshotMinTier()
	{
		KillCountTracker tracker = new KillCountTracker(null);

		Assert.assertTrue(tracker.recordKillCountFromChat("Your Vorkath kill count is: 1,234."));
		Assert.assertEquals(1234, tracker.resolveKillCount("Vorkath"));
		Assert.assertEquals("Vorkath", tracker.getFreshBossSource("Gielinor"));

		Assert.assertTrue(tracker.recordKillCountFromChat("Your completed Chambers of Xeric Challenge Mode count is: 88."));
		Assert.assertEquals(88, tracker.resolveKillCount("Chambers of Xeric"));

		Assert.assertTrue(tracker.recordKillCountFromChat("Your Lunar chest count is: 52."));
		Assert.assertEquals(52, tracker.resolveKillCount("Moons of Peril"));

		Assert.assertTrue(tracker.recordKillCountFromChat("You have completed 410 Hard Treasure Trails."));
		Assert.assertEquals(410, tracker.resolveKillCount("Clue Scroll (Hard)"));

		Assert.assertTrue(tracker.recordKillCountFromChat("Amount of rifts you have closed: 300."));
		Assert.assertEquals(300, tracker.resolveKillCount("Guardians of the Rift"));

		Assert.assertEquals("Vorki", KillCountTracker.extractNewClogItemName("New item added to your collection log: Vorki"));
		Assert.assertTrue(tracker.recordNewClogItem("Vorki"));
		RareUntradeables.PetInfo pet = tracker.resolveRecentClogPet();
		Assert.assertNotNull(pet);
		Assert.assertEquals("Vorki", pet.getName());
		Assert.assertTrue(tracker.consumeNewClogFlag("Vorki"));
		Assert.assertFalse(tracker.consumeNewClogFlag("Vorki"));

		Assert.assertEquals("Venator shard", KillCountTracker.extractNewClogItemName("New item added to your collection log: Venator\u00A0shard"));
		Assert.assertTrue(tracker.recordNewClogItem("Venator\u00A0shard"));
		Assert.assertTrue(tracker.consumeNewClogFlag("Venator shard"));

		// Charged/variant item matching (e.g. CLog "Black mask" vs drop "Black mask (10)")
		Assert.assertTrue(KillCountTracker.clogItemNamesMatch("Black mask (10)", "Black mask"));
		Assert.assertTrue(KillCountTracker.clogItemNamesMatch("Pharaoh's sceptre (uncharged)", "Pharaoh's sceptre"));
		Assert.assertFalse(KillCountTracker.clogItemNamesMatch("Dragon platelegs", "Dragon plateskirt"));
		Assert.assertTrue(tracker.recordNewClogItem("Black mask"));
		Assert.assertTrue(tracker.consumeNewClogFlag("Black mask (10)"));

		// Collection Log Overview VarP ring-buffer diff (single, simultaneous double, 0-clog first/double unlock, and late hydration rejection)
		Assert.assertEquals(
			List.of(19589),
			VarrockHeraldPlugin.extractNewlyShiftedClogItemIds(11832, 5000, new int[]{19589, 11832, 4151, 4087}, 5010, 5000)
		);
		Assert.assertEquals(
			List.of(20851, 20997),
			VarrockHeraldPlugin.extractNewlyShiftedClogItemIds(11832, 5000, new int[]{20851, 20997, 11832, 4151}, 5010, 5010)
		);
		Assert.assertEquals(
			List.of(19589),
			VarrockHeraldPlugin.extractNewlyShiftedClogItemIds(0, 0, new int[]{19589, 0, 0, 0}, 5010, 0)
		);
		Assert.assertEquals(
			List.of(20851, 20997),
			VarrockHeraldPlugin.extractNewlyShiftedClogItemIds(0, 0, new int[]{20851, 20997, 0, 0}, 5010, 5010)
		);
		// Late baseline hydration of an established account (prevItem0 == 0, multiple historical slots) -> must return empty!
		Assert.assertTrue(
			VarrockHeraldPlugin.extractNewlyShiftedClogItemIds(0, 0, new int[]{19589, 11832, 4151, 4087}, 5010, 4900).isEmpty()
		);
		Assert.assertTrue(
			VarrockHeraldPlugin.extractNewlyShiftedClogItemIds(0, 0, new int[]{19589, 11832, 0, 0}, 5010, 4900).isEmpty()
		);
		// Stale/older date jump rejected
		Assert.assertTrue(
			VarrockHeraldPlugin.extractNewlyShiftedClogItemIds(99999, 5050, new int[]{19589, 11832, 4151, 4087}, 5010, 4900).isEmpty()
		);
		Assert.assertTrue(
			VarrockHeraldPlugin.extractNewlyShiftedClogItemIds(19589, 5010, new int[]{19589, 11832, 4151, 4087}, 5010, 5000).isEmpty()
		);
		Assert.assertTrue(
			VarrockHeraldPlugin.extractNewlyShiftedClogItemIds(11832, 5000, new int[]{0, 0, 0, 0}, 0, 0).isEmpty()
		);

		// Native popup notification item extraction (including <br> inside wrapped item names)
		Assert.assertEquals(
			"Heavy frame",
			VarrockHeraldPlugin.extractClogNotificationItemName("New item:<br><br><col=ffffff>Heavy frame</col>")
		);
		Assert.assertEquals(
			"Dragon platelegs",
			VarrockHeraldPlugin.extractClogNotificationItemName("New item:<br><col=ffffff>Dragon<br>platelegs</col>")
		);

		tracker.reset();
		Assert.assertEquals(-1, tracker.resolveKillCount("Vorkath"));
		Assert.assertEquals("Gielinor", tracker.getFreshBossSource("Gielinor"));

		// Derived curated rare untradeable set keeps all 156 entries (62 pets + 94 curated items)
		Assert.assertEquals(156, RareUntradeables.getCuratedItemCount());
		Assert.assertTrue(RareUntradeables.isCuratedRareUntradeable("Sanguine dust"));
		Assert.assertTrue(RareUntradeables.isCuratedRareUntradeable("Olmlet"));
		Assert.assertTrue(RareUntradeables.matchesCustomRule("clue scroll*", "clue scroll (elite)", 12073));
		Assert.assertTrue(RareUntradeables.matchesCustomRule("12073", "clue scroll (elite)", 12073));
		Assert.assertFalse(RareUntradeables.matchesCustomRule("12073", "clue scroll (elite)", -1));

		// Screenshot tier symmetry: MYTHIC includes Pets; PET_UNTRADEABLE matches Pet/Relic only
		Assert.assertTrue(VarrockHeraldPlugin.shouldTakeScreenshot(DropTier.MYTHIC, DropTier.MYTHIC));
		Assert.assertTrue(VarrockHeraldPlugin.shouldTakeScreenshot(DropTier.PET_UNTRADEABLE, DropTier.MYTHIC));
		Assert.assertFalse(VarrockHeraldPlugin.shouldTakeScreenshot(DropTier.LEGENDARY, DropTier.MYTHIC));
		Assert.assertTrue(VarrockHeraldPlugin.shouldTakeScreenshot(DropTier.PET_UNTRADEABLE, DropTier.PET_UNTRADEABLE));
		Assert.assertFalse(VarrockHeraldPlugin.shouldTakeScreenshot(DropTier.MYTHIC, DropTier.PET_UNTRADEABLE));
		Assert.assertTrue(VarrockHeraldPlugin.shouldTakeScreenshot(DropTier.LEGENDARY, DropTier.LEGENDARY));
	}

	@Test
	public void testWildernessWantedPosterMetadataAndLevelParsing()
	{
		Assert.assertEquals(29, VarrockHeraldPlugin.parseWildernessLevelText("Level: 29"));
		Assert.assertEquals(35, VarrockHeraldPlugin.parseWildernessLevelText("<col=ffff00>Level: 35</col><br>71-126"));
		Assert.assertEquals(1, VarrockHeraldPlugin.parseWildernessLevelText("Level: 1"));
		Assert.assertEquals(0, VarrockHeraldPlugin.parseWildernessLevelText("Safe Zone"));
		Assert.assertEquals(0, VarrockHeraldPlugin.parseWildernessLevelText(""));
		Assert.assertEquals(0, VarrockHeraldPlugin.parseWildernessLevelText(null));

		HeraldEdition.FeaturedDrop gem = new HeraldEdition.FeaturedDrop(
			27687, "Voidwaker gem", 1, 42_500_000L, DropTier.LEGENDARY, false, false, false, "1/912"
		);
		HeraldEdition wildyEdition = HeraldEdition.create(
			42, "TinyBad", 0, "Spindel", 318, true, java.util.Collections.singletonList(gem), true, 29
		);
		Assert.assertTrue(wildyEdition.isWilderness());
		Assert.assertEquals(29, wildyEdition.getWildernessLevel());
		Assert.assertTrue(wildyEdition.getHeadline().contains("BOUNTY"));
		Assert.assertNotNull(wildyEdition.getTickerText());
		Assert.assertFalse(wildyEdition.getTickerText().isBlank());
		Assert.assertNotNull(wildyEdition.getNpcQuote());
		Assert.assertFalse(wildyEdition.getNpcQuote().isBlank());

		HeraldEdition normalEdition = HeraldEdition.create(
			43, "TinyBad", 0, "Vorkath", 120, false, java.util.Collections.singletonList(gem)
		);
		Assert.assertFalse(normalEdition.isWilderness());
		Assert.assertEquals(0, normalEdition.getWildernessLevel());
	}

	private static VarrockHeraldPlugin.PendingDrop pending(
		String source,
		String name,
		long value,
		DropTier tier,
		boolean pet,
		boolean wishListed
	)
	{
		return new VarrockHeraldPlugin.PendingDrop(
			source,
			new HeraldEdition.FeaturedDrop(1, name, 1, value, tier, pet || tier == DropTier.PET_UNTRADEABLE, pet, wishListed, null),
			false
		);
	}

	private static void assertRate(String source, String item, String expectedDisplay)
	{
		DropRates.RateInfo info = DropRates.lookup(source, item);
		Assert.assertNotNull("Expected rate for " + source + " -> " + item, info);
		Assert.assertEquals("Unexpected rate for " + source + " -> " + item, expectedDisplay, info.getDisplay());
	}
}
