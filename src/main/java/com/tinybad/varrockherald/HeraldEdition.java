package com.tinybad.varrockherald;

import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class HeraldEdition
{
	private int issueNumber;
	private long timestamp;
	private String playerName;
	private int accountType; // Varbits.ACCOUNT_TYPE: 0=Main, 1=Iron, 2=UIM, 3=HCIM, 4=GIM, 5=HCGIM, 6=UGIM
	private String sourceName;
	private int killCount; // -1 if unknown
	private DropTier primaryTier;
	private volatile boolean newCollectionLog;
	private boolean wishListed;
	private boolean wilderness;
	private int wildernessLevel; // 0 if unknown or outside Wilderness
	private String headline;
	private String leadCopy;
	private String tickerText;
	private String npcQuote;
	private List<FeaturedDrop> drops = new ArrayList<>();
	private transient BufferedImage portraitSnapshot;
	private transient int portraitOffsetX;
	private transient int portraitOffsetY;

	@Data
	@NoArgsConstructor
	@AllArgsConstructor
	public static class FeaturedDrop
	{
		private int itemId;
		private String itemName;
		private int quantity;
		private long totalValue;
		private DropTier tier;
		private boolean untradeable;
		private boolean pet;
		private boolean wishListed;
		private String dropRate; // e.g. "1/512" or null if unknown
	}

	public boolean isDoubleEdition()
	{
		return drops != null && drops.size() >= 2;
	}

	public long getCombinedValue()
	{
		if (drops == null)
		{
			return 0L;
		}
		long sum = 0L;
		for (FeaturedDrop d : drops)
		{
			sum += Math.max(0L, d.getTotalValue());
		}
		return sum;
	}

	public static String formatGp(long gp)
	{
		if (gp >= 1_000_000_000L)
		{
			return String.format(Locale.US, "%.2fB GP", gp / 1_000_000_000.0);
		}
		if (gp >= 1_000_000L)
		{
			return String.format(Locale.US, "%.2fM GP", gp / 1_000_000.0);
		}
		if (gp >= 1_000L)
		{
			return String.format(Locale.US, "%.0fK GP", gp / 1_000.0);
		}
		return gp + " GP";
	}

	public static String formatCombinedDisplay(HeraldEdition edition)
	{
		long gp = edition.getCombinedValue();
		if (gp > 0L)
		{
			return formatGp(gp);
		}
		return edition.isDoubleEdition() ? "RARE DOUBLE" : formatDropValue(edition.getDrops().get(0));
	}

	public static String formatDropValue(FeaturedDrop drop)
	{
		if (drop.isPet())
		{
			return "UNTRADEABLE PET";
		}
		if (drop.isUntradeable() && drop.getTotalValue() <= 0)
		{
			return "RARE UNTRADEABLE";
		}
		return formatGp(drop.getTotalValue());
	}

	public static HeraldEdition create(
		int issueNumber,
		String playerName,
		int accountType,
		String sourceName,
		int killCount,
		boolean newClog,
		List<FeaturedDrop> drops
	)
	{
		return create(issueNumber, playerName, accountType, sourceName, killCount, newClog, drops, false, 0);
	}

	public static HeraldEdition create(
		int issueNumber,
		String playerName,
		int accountType,
		String sourceName,
		int killCount,
		boolean newClog,
		List<FeaturedDrop> drops,
		boolean wilderness,
		int wildernessLevel
	)
	{
		String safePlayer = (playerName == null || playerName.isBlank()) ? "Adventurer" : playerName.trim();
		String safeSource = (sourceName == null || sourceName.isBlank()) ? "Gielinor" : sourceName.trim();

		DropTier bestTier = DropTier.RARE;
		int leadRateDenom = -1;
		boolean anyWishListed = false;
		for (int i = 0; i < drops.size(); i++)
		{
			FeaturedDrop d = drops.get(i);
			if (d.isWishListed())
			{
				anyWishListed = true;
			}
			DropRates.RateInfo rateInfo = DropRates.lookup(safeSource, d.getItemName());
			if (rateInfo != null)
			{
				if (d.getDropRate() == null || d.getDropRate().isBlank())
				{
					d.setDropRate(rateInfo.getDisplay());
				}
				if (i == 0)
				{
					leadRateDenom = rateInfo.getDenominator();
				}
			}
			if (d.getTier().getIntensity() > bestTier.getIntensity()
				|| (d.getTier() == DropTier.MYTHIC && bestTier != DropTier.MYTHIC))
			{
				bestTier = d.getTier();
			}
		}

		FeaturedDrop lead = drops.get(0);
		boolean isDouble = drops.size() >= 2;
		long totalGp = drops.stream().mapToLong(d -> Math.max(0L, d.getTotalValue())).sum();
		String valStr = totalGp > 0L ? formatGp(totalGp) : "";

		String headline = buildHeadline(safePlayer, safeSource, lead, bestTier, isDouble, wilderness);
		String leadCopy = HeraldCopywriter.pickLeadCopy(
			safePlayer,
			safeSource,
			lead.getItemName(),
			valStr,
			killCount,
			leadRateDenom,
			bestTier,
			lead.isPet(),
			isDouble,
			wilderness
		);
		String ticker = wilderness ? HeraldCopywriter.pickWildernessTicker() : HeraldCopywriter.pickTicker();
		boolean hasTradeableDrop = drops.stream().anyMatch(d -> !d.isPet() && !d.isUntradeable() && d.getTotalValue() > 0L);
		String npcQuote = wilderness
			? HeraldCopywriter.pickWildernessNpcQuote(hasTradeableDrop, lead.isPet() && !isDouble)
			: HeraldCopywriter.pickNpcQuote(hasTradeableDrop, lead.isPet() && !isDouble);

		return new HeraldEdition(
			issueNumber,
			System.currentTimeMillis(),
			safePlayer,
			accountType,
			safeSource,
			killCount,
			bestTier,
			newClog,
			anyWishListed,
			wilderness,
			Math.max(0, wildernessLevel),
			headline,
			leadCopy,
			ticker,
			npcQuote,
			new ArrayList<>(drops),
			null,
			0,
			0
		);
	}

	private static String buildHeadline(
		String player,
		String source,
		FeaturedDrop lead,
		DropTier tier,
		boolean isDouble,
		boolean wilderness
	)
	{
		String p = player.toUpperCase(Locale.ROOT);
		if (isDouble)
		{
			return wilderness
				? p + " CLAIMS DOUBLE BOUNTY AT " + source.toUpperCase(Locale.ROOT) + "!!"
				: p + " HITS DOUBLE JACKPOT AT " + source.toUpperCase(Locale.ROOT) + "!!";
		}
		String item = lead.getItemName().toUpperCase(Locale.ROOT);
		if (lead.isPet())
		{
			return p + " FOLLOWED BY " + item + "!";
		}
		if (wilderness)
		{
			switch (tier)
			{
				case MYTHIC:
					return p + " ESCAPES WITH " + item + "!!";
				case LEGENDARY:
					return p + " CLAIMS " + item + " BOUNTY!";
				case PET_UNTRADEABLE:
					return p + " SEIZES " + item + "!";
				default:
					return p + " LOOTS " + item + "!";
			}
		}
		switch (tier)
		{
			case MYTHIC:
				return p + " PULLS " + item + "!!";
			case LEGENDARY:
				return p + " CLAIMS " + item + "!";
			case PET_UNTRADEABLE:
				return p + " UNCOVERS " + item + "!";
			case EPIC:
				return p + " SCORES " + item + "!";
			default:
				return p + " BAGS " + item + "!";
		}
	}
}
