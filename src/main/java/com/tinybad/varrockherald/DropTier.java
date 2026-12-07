package com.tinybad.varrockherald;

import java.awt.Color;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

@Getter
@RequiredArgsConstructor
public enum DropTier
{
	RARE(
		"Rare",
		"RARE FIND",
		1,
		null,
		new Color(0xD8, 0xCE, 0xB9),
		new Color(0xC6, 0xB9, 0x9F),
		new Color(0x1E, 0x19, 0x14),
		new Color(0x4C, 0x43, 0x38),
		new Color(0x1D, 0x4E, 0xD8),
		new Color(0x3B, 0x82, 0xF6),
		new Color(0x2E, 0x27, 0x20),
		false,
		false,
		false,
		false,
		0,
		0,
		"rare.wav",
		"1d4ed8"
	),
	EPIC(
		"Epic",
		"EPIC DROP",
		2,
		"FRONT PAGE FEATURE • VARROCK SQUARE",
		new Color(0xE3, 0xD6, 0xC1),
		new Color(0xD0, 0xBF, 0xA8),
		new Color(0x1D, 0x14, 0x24),
		new Color(0x4C, 0x3B, 0x57),
		new Color(0x7C, 0x3A, 0xED),
		new Color(0xA8, 0x55, 0xF7),
		new Color(0x4C, 0x1D, 0x95),
		false,
		false,
		false,
		false,
		1,
		12,
		"epic.wav",
		"6d28d9"
	),
	LEGENDARY(
		"Legendary",
		"LEGENDARY",
		3,
		"★ SPECIAL GOLDEN EDITION • EXTRA! ★",
		new Color(0xF7, 0xEA, 0xC4),
		new Color(0xE7, 0xCB, 0x8C),
		new Color(0x23, 0x15, 0x07),
		new Color(0x5E, 0x3F, 0x19),
		new Color(0xB4, 0x53, 0x09),
		new Color(0xF5, 0x9E, 0x0B),
		new Color(0xB4, 0x53, 0x09),
		false,
		true,
		false,
		false,
		3,
		28,
		"legendary.wav",
		"b45309"
	),
	MYTHIC(
		"Mythic",
		"MYTHIC!!",
		4,
		"★ STOP THE PRESSES! COLLECTOR EDITION ★",
		new Color(0x1E, 0x19, 0x16),
		new Color(0x12, 0x0F, 0x0D),
		new Color(0xFD, 0xF6, 0xE3),
		new Color(0xD4, 0xC4, 0xA8),
		new Color(0x88, 0x13, 0x37),
		new Color(0xFB, 0xBF, 0x24),
		new Color(0xD9, 0x77, 0x06),
		true,
		true,
		true,
		false,
		6,
		56,
		"mythic.wav",
		"d97706"
	),
	PET_UNTRADEABLE(
		"Pet / Rare",
		"RARE RELIC",
		4,
		"★ ROYAL GAZETTE • PRICELESS EDITION ★",
		new Color(0x11, 0x24, 0x1C),
		new Color(0x0A, 0x17, 0x12),
		new Color(0xF3, 0xF8, 0xF1),
		new Color(0xB7, 0xD6, 0xC4),
		new Color(0x06, 0x5F, 0x46),
		new Color(0x6E, 0xE7, 0xB7),
		new Color(0xCA, 0x8A, 0x04),
		true,
		true,
		false,
		true,
		5,
		36,
		"pet.wav",
		"047857"
	);

	private final String displayName;
	private final String stampLabel;
	private final int intensity;
	private final String editionBanner;
	private final Color paperTop;
	private final Color paperBottom;
	private final Color inkMain;
	private final Color inkMuted;
	private final Color accent;
	private final Color glow;
	private final Color borderColor;
	private final boolean darkEdition;
	private final boolean shimmer;
	private final boolean prismatic;
	private final boolean emeraldSeal;
	private final int fireworkWaves;
	private final int coinCount;
	private final String soundResource;
	private final String chatHex;
}
