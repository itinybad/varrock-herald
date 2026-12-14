package com.tinybad.varrockherald;

import net.runelite.client.config.Config;
import net.runelite.client.config.ConfigGroup;
import net.runelite.client.config.ConfigItem;
import net.runelite.client.config.ConfigSection;
import net.runelite.client.config.Range;

@ConfigGroup(VarrockHeraldConfig.GROUP)
public interface VarrockHeraldConfig extends Config
{
	String GROUP = "varrockherald";

	@ConfigSection(
		name = "Value Thresholds",
		description = "Configure GP thresholds and pricing rules for each newspaper tier.",
		position = 0
	)
	String thresholdsSection = "thresholds";

	@ConfigSection(
		name = "Untradeables & Filters",
		description = "Configure pet, rare untradeable, whitelist, and blacklist rules.",
		position = 1
	)
	String untradeablesSection = "untradeables";

	@ConfigSection(
		name = "Portrait Poses",
		description = "Choose the character pose for each drop tier (or current live pose / custom animation ID & frame).",
		position = 2,
		closedByDefault = true
	)
	String posesSection = "poses";

	@ConfigSection(
		name = "Newspaper Visuals",
		description = "Configure newspaper scale, vertical position, duration, and celebratory effects.",
		position = 3
	)
	String visualsSection = "visuals";

	@ConfigSection(
		name = "Safety & Wilderness",
		description = "Avoid blocking your view in the Wilderness or during active combat.",
		position = 4
	)
	String safetySection = "safety";

	@ConfigSection(
		name = "Audio, Screenshots & Chat",
		description = "Configure synthesized/custom sounds, silent auto-screenshots, and local chat alerts.",
		position = 5
	)
	String audioSection = "audio";

	// ========================
	// VALUE THRESHOLDS
	// ========================

	@Range(min = 0)
	@ConfigItem(
		keyName = "rareThreshold",
		name = "Rare Threshold (GP)",
		description = "Minimum value in GP for Rare (Blue Newsprint) edition. Set 0 to disable.",
		section = thresholdsSection,
		position = 0
	)
	default int rareThreshold()
	{
		return 100_000;
	}

	@Range(min = 0)
	@ConfigItem(
		keyName = "epicThreshold",
		name = "Epic Threshold (GP)",
		description = "Minimum value in GP for Epic (Purple Feature) edition. Set 0 to disable.",
		section = thresholdsSection,
		position = 1
	)
	default int epicThreshold()
	{
		return 1_000_000;
	}

	@Range(min = 0)
	@ConfigItem(
		keyName = "legendaryThreshold",
		name = "Legendary Threshold (GP)",
		description = "Minimum value in GP for Legendary (Golden Shimmer) edition. Set 0 to disable.",
		section = thresholdsSection,
		position = 2
	)
	default int legendaryThreshold()
	{
		return 10_000_000;
	}

	@Range(min = 0)
	@ConfigItem(
		keyName = "mythicThreshold",
		name = "Mythic Threshold (GP)",
		description = "Minimum value in GP for Mythic (Obsidian-Gold Collector's) edition. Set 0 to disable.",
		section = thresholdsSection,
		position = 3
	)
	default int mythicThreshold()
	{
		return 100_000_000;
	}

	@ConfigItem(
		keyName = "useStackValue",
		name = "Use Total Stack Value",
		description = "Evaluate unit price × quantity (e.g. 2x Dragon platelegs). Disable to evaluate single-item value only.",
		section = thresholdsSection,
		position = 4
	)
	default boolean useStackValue()
	{
		return true;
	}

	@ConfigItem(
		keyName = "fallbackToHighAlch",
		name = "Fallback to High Alch Value",
		description = "Use High Alch value when an item has no Grand Exchange price.",
		section = thresholdsSection,
		position = 5
	)
	default boolean fallbackToHighAlch()
	{
		return true;
	}

	enum DoubleEditionMinTier
	{
		RARE("Any Qualified (Rare+)", DropTier.RARE.getIntensity()),
		EPIC("Epic+ / Pet & Relic", DropTier.EPIC.getIntensity()),
		LEGENDARY("Legendary+ / Pet & Relic", DropTier.LEGENDARY.getIntensity()),
		MYTHIC("Mythic / Pet & Relic", DropTier.MYTHIC.getIntensity()),
		OFF("Off (Single Only)", Integer.MAX_VALUE);

		private final String label;
		private final int minIntensity;

		DoubleEditionMinTier(String label, int minIntensity)
		{
			this.label = label;
			this.minIntensity = minIntensity;
		}

		public int getMinIntensity()
		{
			return minIntensity;
		}

		@Override
		public String toString()
		{
			return label;
		}
	}

	@ConfigItem(
		keyName = "doubleEditionMinTier",
		name = "Double Edition Min Tier",
		description = "Minimum tier BOTH simultaneous drops must meet to trigger a Double Jackpot special edition (Pets & Rare Untradeables always qualify when enabled). Lower-tier side loot from the same kill will not hijack or spam extra popups.",
		section = thresholdsSection,
		position = 6
	)
	default DoubleEditionMinTier doubleEditionMinTier()
	{
		return DoubleEditionMinTier.LEGENDARY;
	}

	// ========================
	// UNTRADEABLES & FILTERS
	// ========================

	@ConfigItem(
		keyName = "enablePets",
		name = "Celebrate Pet Drops",
		description = "Publish the Royal Emerald Gazette whenever a pet drop announcement occurs.",
		section = untradeablesSection,
		position = 0
	)
	default boolean enablePets()
	{
		return true;
	}

	@ConfigItem(
		keyName = "enableRareUntradeables",
		name = "Celebrate Rare Untradeables",
		description = "Trigger on built-in curated rare untradeables (boss heads, raid kits/dust, mutagens, champion scrolls, jars, etc.).",
		section = untradeablesSection,
		position = 1
	)
	default boolean enableRareUntradeables()
	{
		return true;
	}

	@ConfigItem(
		keyName = "customWhitelist",
		name = "Custom Whitelist",
		description = "Comma-separated item names or IDs that always trigger (supports trailing * wildcard, e.g. 'clue scroll*').",
		section = untradeablesSection,
		position = 2
	)
	default String customWhitelist()
	{
		return "";
	}

	@ConfigItem(
		keyName = "customBlacklist",
		name = "Custom Blacklist",
		description = "Comma-separated item names or IDs to never trigger on.",
		section = untradeablesSection,
		position = 3
	)
	default String customBlacklist()
	{
		return "";
	}

	// ========================
	// PORTRAIT POSES (PER-TIER)
	// ========================

	@ConfigItem(
		keyName = "rareEmote",
		name = "Rare Pose",
		description = "Character pose for Rare drops.",
		section = posesSection,
		position = 0
	)
	default PlayerPortraitRenderer.PortraitEmote rareEmote()
	{
		return PlayerPortraitRenderer.PortraitEmote.JOG;
	}

	@ConfigItem(
		keyName = "epicEmote",
		name = "Epic Pose",
		description = "Character pose for Epic drops.",
		section = posesSection,
		position = 1
	)
	default PlayerPortraitRenderer.PortraitEmote epicEmote()
	{
		return PlayerPortraitRenderer.PortraitEmote.FLEX;
	}

	@ConfigItem(
		keyName = "legendaryEmote",
		name = "Legendary Pose",
		description = "Character pose for Legendary drops.",
		section = posesSection,
		position = 2
	)
	default PlayerPortraitRenderer.PortraitEmote legendaryEmote()
	{
		return PlayerPortraitRenderer.PortraitEmote.PANIC;
	}

	@ConfigItem(
		keyName = "mythicEmote",
		name = "Mythic Pose",
		description = "Character pose for Mythic drops.",
		section = posesSection,
		position = 3
	)
	default PlayerPortraitRenderer.PortraitEmote mythicEmote()
	{
		return PlayerPortraitRenderer.PortraitEmote.ZOMBIE_DANCE;
	}

	@ConfigItem(
		keyName = "petDoubleEmote",
		name = "Pet / Double Pose",
		description = "Character pose for Pet, Rare Untradeable, and Double Jackpot editions.",
		section = posesSection,
		position = 4
	)
	default PlayerPortraitRenderer.PortraitEmote petDoubleEmote()
	{
		return PlayerPortraitRenderer.PortraitEmote.SALUTE;
	}

	@ConfigItem(
		keyName = "customEmoteId",
		name = "Custom Anim ID",
		description = "OSRS Animation ID used when any tier pose is set to Custom Anim ID.",
		section = posesSection,
		position = 5
	)
	default int customEmoteId()
	{
		return 862;
	}

	@Range(min = 0, max = 200)
	@ConfigItem(
		keyName = "customEmoteFrame",
		name = "Custom Anim Frame",
		description = "Exact animation frame index used when any tier pose is set to Custom Anim ID.",
		section = posesSection,
		position = 6
	)
	default int customEmoteFrame()
	{
		return 8;
	}

	// ========================
	// NEWSPAPER VISUALS
	// ========================

	@Range(min = 60, max = 140)
	@ConfigItem(
		keyName = "scalePercent",
		name = "Newspaper Scale (%)",
		description = "Scale of the Varrock Herald broadsheet on screen (60% to 140%).",
		section = visualsSection,
		position = 0
	)
	default int scalePercent()
	{
		return 100;
	}

	@Range(min = 10, max = 350)
	@ConfigItem(
		keyName = "topOffsetPx",
		name = "Top Margin (px)",
		description = "Vertical distance from the top edge of the game viewport.",
		section = visualsSection,
		position = 1
	)
	default int topOffsetPx()
	{
		return 44;
	}

	@Range(min = 2000, max = 12000)
	@ConfigItem(
		keyName = "displayDurationMs",
		name = "Display Duration (ms)",
		description = "Base duration the newspaper stays on screen (high tiers stay slightly longer).",
		section = visualsSection,
		position = 2
	)
	default int displayDurationMs()
	{
		return 5200;
	}

	@ConfigItem(
		keyName = "spinEntrance",
		name = "Classic Spinning Entrance",
		description = "Spin the newspaper into view like a classic breaking-news broadsheet.",
		section = visualsSection,
		position = 3
	)
	default boolean spinEntrance()
	{
		return true;
	}

	@ConfigItem(
		keyName = "enableWaxSeal",
		name = "Wax Seal Stamp Slam",
		description = "Slam a pixel-art wax seal onto the bottom-right corner after landing.",
		section = visualsSection,
		position = 4
	)
	default boolean enableWaxSeal()
	{
		return true;
	}

	@ConfigItem(
		keyName = "enableFireworks",
		name = "High-Tier Fireworks",
		description = "Burst OSRS-style fireworks beside the paper for Epic+ and Pet drops.",
		section = visualsSection,
		position = 5
	)
	default boolean enableFireworks()
	{
		return true;
	}

	@ConfigItem(
		keyName = "enableCoinRain",
		name = "Spinning GP Coin Fountain",
		description = "Shower spinning golden GP coins on Legendary, Mythic, Pet, and Double drops.",
		section = visualsSection,
		position = 6
	)
	default boolean enableCoinRain()
	{
		return true;
	}

	enum MastheadDateFormat
	{
		DATE_ONLY("Date Only (DEC 07, 2026)"),
		LOCAL_DATE_TIME("Local Date & Time"),
		UTC_DATE_TIME("UTC Date & Time"),
		OFF("Off");

		private final String label;

		MastheadDateFormat(String label)
		{
			this.label = label;
		}

		@Override
		public String toString()
		{
			return label;
		}
	}

	@ConfigItem(
		keyName = "mastheadDateFormat",
		name = "Masthead Date / Time",
		description = "Display the drop date or timestamp beneath the issue number on the masthead (useful for Bingo/clan proof screenshots).",
		section = visualsSection,
		position = 7
	)
	default MastheadDateFormat mastheadDateFormat()
	{
		return MastheadDateFormat.DATE_ONLY;
	}

	@ConfigItem(
		keyName = "suppressNativeClogPopup",
		name = "Suppress Native CLog Popup",
		description = "Hide the default OSRS Collection Log popup when The Varrock Herald celebrates that item (junk CLogs and Combat Achievements remain visible).",
		section = visualsSection,
		position = 8
	)
	default boolean suppressNativeClogPopup()
	{
		return true;
	}

	@ConfigItem(
		keyName = "enablePreviewMode",
		name = "Enable Preview & Test Tools",
		description = "Show the Live Preview test buttons in the side panel and enable the ::herald chat command for testing layouts, poses, and audio.",
		section = visualsSection,
		position = 9
	)
	default boolean enablePreviewMode()
	{
		return false;
	}

	// ========================
	// SAFETY & WILDERNESS
	// ========================

	enum WildernessMode
	{
		ABOVE_CHATBOX("Above Chatbox"),
		OVER_CHATBOX("Over Chatbox"),
		DELAY_UNTIL_SAFE("Delay Until Safe"),
		ARCHIVE_ONLY("Archive Only (No Popup)"),
		NORMAL("Normal (Top Center)");

		private final String label;

		WildernessMode(String label)
		{
			this.label = label;
		}

		@Override
		public String toString()
		{
			return label;
		}
	}

	@ConfigItem(
		keyName = "wildernessMode",
		name = "Wilderness Display Mode",
		description = "How editions behave inside the Wilderness: Above Chatbox (compact, bottom-left above chat), Over Chatbox (fits over the chatbox area so 3D view stays 100% clear), Delay Until Safe (hold popup until you leave the Wilderness), Archive Only, or Normal.",
		section = safetySection,
		position = 0
	)
	default WildernessMode wildernessMode()
	{
		return WildernessMode.ABOVE_CHATBOX;
	}

	@ConfigItem(
		keyName = "wildernessWantedPoster",
		name = "Wilderness Wanted Poster",
		description = "Style drops earned inside the Wilderness as a scorched horizontal Wanted Bounty Poster (keeps your chosen Wilderness placement and safety rules).",
		section = safetySection,
		position = 1
	)
	default boolean wildernessWantedPoster()
	{
		return true;
	}

	@ConfigItem(
		keyName = "fadeOnHover",
		name = "Fade on Mouse Hover",
		description = "Smoothly fade the newspaper to low opacity whenever your mouse moves over it so you can see and click straight through.",
		section = safetySection,
		position = 2
	)
	default boolean fadeOnHover()
	{
		return true;
	}

	@ConfigItem(
		keyName = "dismissOnDamage",
		name = "Dismiss on Damage",
		description = "Immediately fade out the active newspaper if you take damage (damage > 0, ignoring heals and 0-damage blocks). Drops remain saved in your Archive.",
		section = safetySection,
		position = 3
	)
	default boolean dismissOnDamage()
	{
		return true;
	}

	// ========================
	// AUDIO, SCREENSHOTS & CHAT
	// ========================

	@ConfigItem(
		keyName = "enableSound",
		name = "Play Herald Fanfares",
		description = "Play tier-scaled newspaper fanfare and wax stamp audio. Custom WAVs can be placed in ~/.runelite/plugin-data/varrock-herald/sounds/.",
		section = audioSection,
		position = 0
	)
	default boolean enableSound()
	{
		return true;
	}

	@Range(min = 0, max = 100)
	@ConfigItem(
		keyName = "soundVolume",
		name = "Sound Volume (%)",
		description = "Audio playback volume (0 to 100%).",
		section = audioSection,
		position = 1
	)
	default int soundVolume()
	{
		return 75;
	}

	@ConfigItem(
		keyName = "autoScreenshot",
		name = "Silent Auto-Screenshot",
		description = "Silently capture a screenshot at the peak visual moment (with the front page & wax seal visible, zero screen flash).",
		section = audioSection,
		position = 2
	)
	default boolean autoScreenshot()
	{
		return true;
	}

	@ConfigItem(
		keyName = "screenshotMinTier",
		name = "Screenshot Min Tier",
		description = "Minimum tier required to trigger silent auto-screenshot.",
		section = audioSection,
		position = 3
	)
	default DropTier screenshotMinTier()
	{
		return DropTier.LEGENDARY;
	}

	@ConfigItem(
		keyName = "localChatAnnouncement",
		name = "Local Chat Announcement",
		description = "Print a colored Varrock Herald breaking-news line in your local chatbox.",
		section = audioSection,
		position = 4
	)
	default boolean localChatAnnouncement()
	{
		return true;
	}
}
