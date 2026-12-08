package com.tinybad.varrockherald;

import com.google.gson.Gson;
import java.awt.Rectangle;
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

	private static void assertRate(String source, String item, String expectedDisplay)
	{
		DropRates.RateInfo info = DropRates.lookup(source, item);
		Assert.assertNotNull("Expected rate for " + source + " -> " + item, info);
		Assert.assertEquals("Unexpected rate for " + source + " -> " + item, expectedDisplay, info.getDisplay());
	}
}
