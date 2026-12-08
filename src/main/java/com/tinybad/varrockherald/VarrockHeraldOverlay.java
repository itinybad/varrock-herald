package com.tinybad.varrockherald;

import java.awt.AlphaComposite;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Composite;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.GradientPaint;
import java.awt.Graphics2D;
import java.awt.Polygon;
import java.awt.RadialGradientPaint;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.geom.AffineTransform;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Point2D;
import java.awt.image.BufferedImage;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.function.Consumer;
import javax.inject.Inject;
import javax.inject.Singleton;
import lombok.extern.slf4j.Slf4j;
import net.runelite.api.Client;
import net.runelite.api.IconID;
import net.runelite.api.IndexedSprite;
import net.runelite.api.Point;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.widgets.Widget;
import net.runelite.client.game.ItemManager;
import net.runelite.client.ui.FontManager;
import net.runelite.client.ui.overlay.Overlay;
import net.runelite.client.ui.overlay.OverlayLayer;
import net.runelite.client.ui.overlay.OverlayPosition;
import net.runelite.client.util.AsyncBufferedImage;
import net.runelite.client.util.ImageUtil;

@Slf4j
@Singleton
public class VarrockHeraldOverlay extends Overlay
{
	public enum Placement
	{
		TOP_CENTER,
		ABOVE_CHATBOX,
		OVER_CHATBOX
	}

	private static final long SCREENSHOT_MS = 1120L;
	private static final long QUEUED_FAST_DURATION_MS = 3200L;
	private static final long DISMISS_FADE_MS = 160L;
	private static final float HOVER_MIN_ALPHA = 0.15f;
	private static final double HOVER_PADDING_PX = 10.0;

	private static final DateTimeFormatter FMT_DATE_ONLY =
		DateTimeFormatter.ofPattern("MMM dd, yyyy", Locale.US);
	private static final DateTimeFormatter FMT_LOCAL_DATE_TIME =
		DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.US);
	private static final DateTimeFormatter FMT_UTC_DATE_TIME =
		DateTimeFormatter.ofPattern("MM-dd HH:mm 'UTC'", Locale.US);

	private final Client client;
	private final VarrockHeraldConfig config;
	private final ItemManager itemManager;
	private final HeraldSoundPlayer soundPlayer;

	private final BufferedImage crimsonSeal;
	private final BufferedImage emeraldSeal;
	private final Map<Integer, BufferedImage> modIconCache = new HashMap<>();

	private final Random rng = new Random();
	private final Deque<QueuedEdition> queue = new ArrayDeque<>();
	private final List<FireworkParticle> fireworks = new ArrayList<>();
	private final List<CoinParticle> coins = new ArrayList<>();
	private final List<WaxParticle> waxPuffs = new ArrayList<>();

	private ActivePress active;
	private volatile Consumer<HeraldEdition> screenshotCallback;
	private volatile boolean clearParticlesRequested;
	private long lastFrameNanos;
	private float hoverAlpha = 1.0f;

	@Inject
	public VarrockHeraldOverlay(
		Client client,
		VarrockHeraldConfig config,
		ItemManager itemManager,
		HeraldSoundPlayer soundPlayer
	)
	{
		this.client = client;
		this.config = config;
		this.itemManager = itemManager;
		this.soundPlayer = soundPlayer;

		setPosition(OverlayPosition.DYNAMIC);
		setLayer(OverlayLayer.ALWAYS_ON_TOP);
		setPriority(PRIORITY_HIGHEST);

		this.crimsonSeal = safeLoadImage("seal_crimson.png");
		this.emeraldSeal = safeLoadImage("seal_emerald.png");
	}

	public void setScreenshotCallback(Consumer<HeraldEdition> callback)
	{
		this.screenshotCallback = callback;
	}

	private BufferedImage safeLoadImage(String resource)
	{
		try
		{
			return ImageUtil.loadImageResource(VarrockHeraldPlugin.class, resource);
		}
		catch (Exception ex)
		{
			log.warn("Could not load Varrock Herald asset {}", resource, ex);
			return null;
		}
	}

	public synchronized void enqueue(HeraldEdition edition, boolean interruptCurrent, boolean allowScreenshot)
	{
		enqueue(edition, interruptCurrent, allowScreenshot, Placement.TOP_CENTER);
	}

	public synchronized void enqueue(
		HeraldEdition edition,
		boolean interruptCurrent,
		boolean allowScreenshot,
		Placement placement
	)
	{
		if (edition == null || edition.getPrimaryTier() == null || edition.getDrops() == null || edition.getDrops().isEmpty())
		{
			return;
		}
		Placement resolvedPlacement = placement != null ? placement : Placement.TOP_CENTER;
		if (interruptCurrent)
		{
			queue.clear();
			startEdition(edition, allowScreenshot, resolvedPlacement);
			return;
		}
		queue.addLast(new QueuedEdition(edition, allowScreenshot, resolvedPlacement));
		// Priority sort queued items (highest intensity / value first)
		List<QueuedEdition> sorted = new ArrayList<>(queue);
		sorted.sort(Comparator
			.comparingInt((QueuedEdition q) -> q.edition.getPrimaryTier().getIntensity()).reversed()
			.thenComparing(Comparator.comparingLong((QueuedEdition q) -> q.edition.getCombinedValue()).reversed()));
		queue.clear();
		queue.addAll(sorted);

		if (active == null)
		{
			startNext();
		}
	}

	public synchronized boolean hasActivePress()
	{
		return active != null && active.dismissStartMs == 0L;
	}

	public synchronized void dismissAllSmoothly()
	{
		queue.clear();
		if (active != null && active.dismissStartMs == 0L)
		{
			active.dismissStartMs = System.currentTimeMillis();
		}
		clearParticlesRequested = true;
	}

	public synchronized void clearAll()
	{
		queue.clear();
		active = null;
		clearParticlesRequested = true;
		modIconCache.clear();
	}

	private void startNext()
	{
		QueuedEdition next = queue.pollFirst();
		if (next != null)
		{
			startEdition(next.edition, next.allowScreenshot, next.placement);
		}
		else
		{
			active = null;
		}
	}

	private static final class QueuedEdition
	{
		final HeraldEdition edition;
		final boolean allowScreenshot;
		final Placement placement;

		QueuedEdition(HeraldEdition edition, boolean allowScreenshot, Placement placement)
		{
			this.edition = edition;
			this.allowScreenshot = allowScreenshot;
			this.placement = placement;
		}
	}

	private void startEdition(HeraldEdition edition, boolean allowScreenshot, Placement placement)
	{
		long baseMs = Math.max(2000L, config.displayDurationMs());
		long tierBonus = (edition.getPrimaryTier().getIntensity() - 1) * 450L + (edition.isDoubleEdition() ? 700L : 0L);
		active = new ActivePress(edition, System.currentTimeMillis(), baseMs + tierBonus, allowScreenshot, placement);
		soundPlayer.playTierFanfare(edition.getPrimaryTier(), edition.isDoubleEdition());
	}

	@Override
	public Dimension render(Graphics2D g)
	{
		if (clearParticlesRequested)
		{
			clearParticlesRequested = false;
			fireworks.clear();
			coins.clear();
			waxPuffs.clear();
		}
		long nowNanos = System.nanoTime();
		float dt = lastFrameNanos == 0L ? 0.016f : Math.min(0.05f, (nowNanos - lastFrameNanos) / 1_000_000_000.0f);
		lastFrameNanos = nowNanos;
		float step = dt * 60.0f;

		ActivePress current;
		int queuedCount;
		HeraldEdition nextQueued;
		synchronized (this)
		{
			current = active;
			queuedCount = queue.size();
			QueuedEdition peek = queue.peekFirst();
			nextQueued = peek != null ? peek.edition : null;
		}

		if (current == null && fireworks.isEmpty() && coins.isEmpty() && waxPuffs.isEmpty())
		{
			hoverAlpha = 1.0f;
			return null;
		}

		int cw = client.getCanvasWidth();
		int ch = client.getCanvasHeight();
		int vw = client.getViewportWidth();
		int vh = client.getViewportHeight();
		if (vw <= 0 || vh <= 0)
		{
			vw = cw;
			vh = ch;
		}
		if (cw <= 0 || ch <= 0)
		{
			cw = vw;
			ch = vh;
		}
		if (vw <= 0 || vh <= 0)
		{
			return null;
		}

		Graphics2D g2 = (Graphics2D) g.create();
		try
		{
			g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_OFF);
			g2.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);

			updateAndDrawFireworks(g2, step);

			if (current != null)
			{
				renderActivePress(g2, current, vw, vh, cw, ch, dt, queuedCount, nextQueued);
			}
			else
			{
				hoverAlpha = 1.0f;
			}

			updateAndDrawCoins(g2, step, Math.max(vh, ch));
			updateAndDrawWaxPuffs(g2, step);
		}
		finally
		{
			g2.dispose();
		}

		return null;
	}

	private void renderActivePress(
		Graphics2D g2,
		ActivePress press,
		int vw,
		int vh,
		int cw,
		int ch,
		float dt,
		int queuedCount,
		HeraldEdition nextQueued
	)
	{
		long now = System.currentTimeMillis();
		long elapsed = Math.max(0L, now - press.startMs);
		long totalMs = queuedCount > 0 ? Math.min(press.durationMs, QUEUED_FAST_DURATION_MS) : press.durationMs;

		boolean dismissing = press.dismissStartMs > 0L;
		float dismissAlpha = 1.0f;
		if (dismissing)
		{
			long dismissElapsed = Math.max(0L, now - press.dismissStartMs);
			if (dismissElapsed >= DISMISS_FADE_MS)
			{
				synchronized (this)
				{
					if (active == press)
					{
						active = null;
					}
				}
				hoverAlpha = 1.0f;
				return;
			}
			dismissAlpha = (float) Math.max(0.0, 1.0 - (double) dismissElapsed / DISMISS_FADE_MS);
		}
		else if (elapsed >= totalMs)
		{
			synchronized (this)
			{
				if (active == press)
				{
					startNext();
				}
			}
			return;
		}

		HeraldEdition edition = press.edition;
		DropTier tier = edition.getPrimaryTier();
		boolean isDouble = edition.isDoubleEdition();

		double userScale = Math.max(0.6, Math.min(1.4, config.scalePercent() / 100.0));
		int pw = isDouble ? 476 : 458;
		int ph = isDouble ? 242 : 226;

		Rectangle chatAreaBounds = null;
		Rectangle chatControlsBounds = null;
		if (press.placement != Placement.TOP_CENTER)
		{
			chatAreaBounds = getVisibleWidgetBounds(InterfaceID.Chatbox.CHATAREA);
			chatControlsBounds = getVisibleWidgetBounds(InterfaceID.Chatbox.CONTROLS);
		}
		LayoutBox layout = computeLayout(
			press.placement,
			pw,
			ph,
			userScale,
			config.topOffsetPx(),
			vw,
			vh,
			cw,
			ch,
			chatAreaBounds,
			chatControlsBounds
		);
		double effectiveScale = layout.scale;
		int cx = layout.cx;
		int cy = layout.cy;
		boolean compactWildy = layout.compactWilderness;

		// Smoothly fade on mouse hover so players can see and click straight through without blocking clicks
		boolean hovered = false;
		if (config.fadeOnHover())
		{
			Point mouse = client.getMouseCanvasPosition();
			if (mouse != null && mouse.getX() >= 0 && mouse.getY() >= 0)
			{
				double halfW = (pw * effectiveScale) / 2.0 + HOVER_PADDING_PX;
				double halfH = (ph * effectiveScale) / 2.0 + HOVER_PADDING_PX;
				hovered = Math.abs(mouse.getX() - cx) <= halfW && Math.abs(mouse.getY() - cy) <= halfH;
			}
		}
		float targetHoverAlpha = hovered ? HOVER_MIN_ALPHA : 1.0f;
		float lerpRate = Math.min(1.0f, Math.max(0.15f, dt * 14.0f));
		hoverAlpha += (targetHoverAlpha - hoverAlpha) * lerpRate;

		long landMs = compactWildy ? 260L : landingDurationFor(tier, isDouble);
		long stampMs = compactWildy ? 560L : stampDelayFor(tier, isDouble);
		boolean hasWaxSeal = isDouble || tier != DropTier.RARE;

		double progress = Math.min(1.0, (double) elapsed / totalMs);
		float exitAlpha = progress > 0.87 ? (float) Math.max(0.0, 1.0 - (progress - 0.87) / 0.13) : 1.0f;

		double enterT = Math.min(1.0, (double) elapsed / landMs);
		double easeOut = 1.0 - Math.pow(1.0 - enterT, 3.0);

		// Landing particle bursts (suppressed in compact Wilderness placement or while dismissing)
		if (!dismissing && elapsed >= landMs && !press.landedDone)
		{
			press.landedDone = true;
			if (!compactWildy && config.enableCoinRain() && (tier.getCoinCount() > 0 || isDouble))
			{
				spawnCoins(cx, cy, isDouble ? 56 : tier.getCoinCount());
			}
		}

		// Delayed wax seal SLAM (Epic+, Pet & Double only; Rare uses a quiet printed rubber ink stamp)
		if (!dismissing && hasWaxSeal && config.enableWaxSeal() && elapsed >= stampMs && !press.stampDone)
		{
			press.stampDone = true;
			soundPlayer.playWaxStamp();
			if (!compactWildy)
			{
				Color puffCol = (tier.isEmeraldSeal() && !isDouble) ? new Color(0x10, 0xB9, 0x81) : new Color(0xDC, 0x26, 0x26);
				int puffX = (int) (cx + ((pw / 2.0) - 24) * effectiveScale);
				int puffY = (int) (cy + ((ph / 2.0) - 26) * effectiveScale);
				spawnWaxPuff(puffX, puffY, puffCol);
				if (isDouble || tier == DropTier.MYTHIC)
				{
					spawnWaxPuff(puffX, puffY, new Color(0xFB, 0xBF, 0x24));
				}
			}
		}

		// Silent peak-moment auto-screenshot (real drops only, never previews, archive replays, or mid-dismiss!)
		if (!dismissing && press.allowScreenshot && elapsed >= SCREENSHOT_MS && !press.screenshotDone)
		{
			press.screenshotDone = true;
			Consumer<HeraldEdition> cb = screenshotCallback;
			if (cb != null)
			{
				cb.accept(edition);
			}
		}

		// Flanking OSRS 99-style fireworks (disabled in compact Wilderness placement to keep sightlines clear)
		int fwTotal = (!dismissing && !compactWildy && config.enableFireworks()) ? (isDouble ? 6 : tier.getFireworkWaves()) : 0;
		if (fwTotal > 0 && elapsed > landMs)
		{
			int wave = (int) ((elapsed - landMs) / 540L);
			if (wave > press.lastFireworkWave && wave < fwTotal)
			{
				press.lastFireworkWave = wave;
				int sideSpread = Math.max(70, (int) (pw * effectiveScale * 0.52) + 45);
				int lx = Math.max(40, cx - sideSpread - rng.nextInt(70));
				int rx = Math.min(vw - 40, cx + sideSpread + rng.nextInt(70));
				int fy = Math.max(45, cy - 55 + rng.nextInt(110));
				spawnFirework(lx, fy, tier);
				if (tier.getIntensity() >= 3 || isDouble)
				{
					DropTier rightTier = edition.getDrops().get(edition.getDrops().size() - 1).getTier();
					spawnFirework(rx, fy + rng.nextInt(50) - 25, rightTier);
				}
			}
		}

		Color liveGlow = (tier.isPrismatic() || isDouble)
			? breathingGoldLeaf(now)
			: tier.getGlow();

		// Subtle screen-edge radial aura for Legendary / Mythic / Pet / Double
		// Suppressed in compact Wilderness placement so it never resembles a Wilderness Player Alarm flash
		if (!compactWildy && (tier.getIntensity() >= 3 || isDouble))
		{
			float pulse = (float) ((0.12 + 0.05 * Math.sin(now / 180.0)) * exitAlpha * easeOut * dismissAlpha * hoverAlpha);
			if (pulse > 0.01f)
			{
				Composite prev = g2.getComposite();
				g2.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, pulse));
				float radius = Math.max(220f, vw * 0.62f);
				RadialGradientPaint aura = new RadialGradientPaint(
					new Point2D.Float(vw / 2f, vh / 2f),
					radius,
					new float[]{0.45f, 1.0f},
					new Color[]{new Color(0, 0, 0, 0), liveGlow}
				);
				g2.setPaint(aura);
				g2.fillRect(0, 0, vw, vh);
				g2.setComposite(prev);
			}
		}

		AffineTransform savedTx = g2.getTransform();
		Composite savedComp = g2.getComposite();

		// When scaled away from 1:1 (e.g. <100% user scale or Over Chatbox fit), RuneScape's 1px bitmap font
		// drops strokes under ANTIALIAS_OFF + slight tilt. Switch to crisp antialiased fractional metrics & level
		// alignment so scaled editions remain sharp and fully legible, while preserving the vintage un-antialiased
		// tilted print look at native 100% scale.
		boolean useScaledCrispHints = Math.abs(effectiveScale - 1.0) >= 0.01;
		if (useScaledCrispHints)
		{
			g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
			g2.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS, RenderingHints.VALUE_FRACTIONALMETRICS_ON);
			g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
			g2.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
		}

		double finalTilt = useScaledCrispHints ? 0.0 : -0.012;
		double animScale = effectiveScale;
		double angle = finalTilt;
		double slideY = 0.0;
		float enterAlpha = 1.0f;

		if (enterT < 1.0)
		{
			if (compactWildy)
			{
				// Fast, tight bottom-left slide-in with zero screen-sweeping spin
				slideY = 16.0 * (1.0 - easeOut);
				animScale = (0.90 + 0.10 * easeOut) * effectiveScale;
				enterAlpha = (float) Math.min(1.0, 0.20 + 0.80 * easeOut);
			}
			else if (!config.spinEntrance())
			{
				slideY = -18.0 * (1.0 - easeOut);
				animScale = (0.86 + 0.14 * easeOut) * effectiveScale;
				enterAlpha = (float) Math.min(1.0, 0.20 + 0.80 * easeOut);
			}
			else if (isDouble || tier == DropTier.MYTHIC)
			{
				// Mythic / Double: dramatic 2.5-spin rush to 1.14x overshoot, then heavy press SLAM back to 1.0x!
				if (enterT < 0.72)
				{
					double t1 = enterT / 0.72;
					double e1 = 1.0 - Math.pow(1.0 - t1, 3.0);
					animScale = (0.12 + 1.02 * e1) * effectiveScale;
					angle = (1.0 - e1) * Math.PI * 5.0 + finalTilt;
				}
				else
				{
					double t2 = (enterT - 0.72) / 0.28;
					double e2 = t2 * t2;
					animScale = (1.14 - 0.14 * e2) * effectiveScale;
					angle = finalTilt;
				}
			}
			else if (tier == DropTier.PET_UNTRADEABLE)
			{
				// Pet / Rare: graceful royal letter descent with gentle pendulum sway (no frantic spin)
				slideY = -72.0 * (1.0 - easeOut);
				animScale = (0.86 + 0.14 * easeOut) * effectiveScale;
				angle = finalTilt + Math.sin(enterT * Math.PI * 1.5) * 0.11 * (1.0 - enterT);
				enterAlpha = (float) Math.min(1.0, 0.15 + 0.85 * easeOut);
			}
			else if (tier == DropTier.LEGENDARY)
			{
				// Legendary: classic 2-rotation EXTRA! broadsheet spin
				animScale = (0.10 + 0.90 * easeOut) * effectiveScale;
				angle = (1.0 - easeOut) * Math.PI * 4.0 + finalTilt;
			}
			else if (tier == DropTier.EPIC)
			{
				// Epic: brisk single-rotation newsboy flick
				slideY = -22.0 * (1.0 - easeOut);
				animScale = (0.38 + 0.62 * easeOut) * effectiveScale;
				angle = (1.0 - easeOut) * Math.PI * 2.0 + finalTilt;
			}
			else
			{
				// Rare: crisp, calm morning-paper slide-down (no spin, no shake)
				slideY = -54.0 * (1.0 - easeOut);
				animScale = (0.94 + 0.06 * easeOut) * effectiveScale;
				enterAlpha = (float) Math.min(1.0, 0.25 + 0.75 * easeOut);
			}
		}

		float combinedAlpha = Math.max(0.0f, Math.min(1.0f, exitAlpha * enterAlpha * dismissAlpha * hoverAlpha));
		g2.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, combinedAlpha));

		// Impact & stamp slam jolts (scaled by tier; disabled in compact Wilderness placement or mid-dismiss)
		double jx = 0.0;
		double jy = 0.0;
		if (!compactWildy && !dismissing)
		{
			if ((isDouble || tier == DropTier.MYTHIC) && config.spinEntrance()
				&& elapsed >= landMs && elapsed < landMs + 140L)
			{
				double mag = (1.0 - (elapsed - landMs) / 140.0) * 3.5;
				jx += (rng.nextDouble() - 0.5) * mag;
				jy += (rng.nextDouble() - 0.5) * mag;
			}
			if (hasWaxSeal && config.enableWaxSeal() && elapsed >= stampMs && elapsed < stampMs + 160L)
			{
				double joltStrength = stampJoltFor(tier, isDouble);
				double mag = (1.0 - (elapsed - stampMs) / 160.0) * joltStrength;
				jx += (rng.nextDouble() - 0.5) * mag;
				jy += (rng.nextDouble() - 0.5) * mag;
			}
		}

		g2.translate(cx + jx, cy + slideY + jy);
		g2.rotate(angle);
		g2.scale(animScale, animScale);

		int ox = -pw / 2;
		int oy = -ph / 2;

		// Expanding golden press-slam shockwave ring for Mythic / Double!
		if (!compactWildy && (isDouble || tier == DropTier.MYTHIC) && elapsed >= landMs && elapsed < landMs + 340L)
		{
			double rt = (elapsed - landMs) / 340.0;
			int expand = (int) Math.round(rt * 28.0);
			int ringAlpha = (int) Math.round((1.0 - rt) * 140.0);
			g2.setColor(new Color(liveGlow.getRed(), liveGlow.getGreen(), liveGlow.getBlue(), Math.max(0, ringAlpha)));
			g2.setStroke(new BasicStroke((float) (2.5 - rt * 1.5)));
			g2.drawRect(ox - expand, oy - expand, pw + expand * 2, ph + expand * 2);
		}

		// Soft outer glow/shadow behind paper
		g2.setColor(new Color(0, 0, 0, 110));
		g2.fillRect(ox + 9, oy + 9, pw, ph);
		if (tier.getIntensity() >= 3 || isDouble)
		{
			g2.setColor(new Color(liveGlow.getRed(), liveGlow.getGreen(), liveGlow.getBlue(), 65));
			g2.fillRect(ox - 4, oy - 4, pw + 8, ph + 8);
		}

		// Stacked folded newspaper sheets underneath
		g2.setColor(tier.isDarkEdition() ? new Color(0x3A, 0x2A, 0x16) : new Color(0xA8, 0x9A, 0x7E));
		g2.fillRect(ox + 6, oy + 6, pw, ph);
		g2.setColor(tier.isDarkEdition() ? new Color(0x52, 0x3B, 0x1E) : new Color(0xBF, 0xB1, 0x95));
		g2.fillRect(ox + 3, oy + 3, pw, ph);

		// Main folded broadsheet polygon with pixel-stepped bottom fold edge
		Polygon sheet = new Polygon();
		sheet.addPoint(ox, oy);
		sheet.addPoint(ox + pw, oy);
		sheet.addPoint(ox + pw, oy + ph - 4);
		for (int bx = ox + pw; bx >= ox; bx -= 16)
		{
			int jag = ((bx / 16) % 2 == 0) ? 0 : 3;
			sheet.addPoint(bx, oy + ph - jag);
		}
		g2.setPaint(new GradientPaint(0, oy, tier.getPaperTop(), 0, oy + ph, tier.getPaperBottom()));
		g2.fillPolygon(sheet);

		// Subtle archival paper grain (delicate enough to avoid a lined-notebook look)
		g2.setColor(tier.isDarkEdition() ? new Color(255, 224, 150, 6) : new Color(40, 28, 14, 4));
		for (int gy = oy + 6; gy < oy + ph - 6; gy += 6)
		{
			g2.fillRect(ox + 4, gy, pw - 8, 1);
		}

		// Double crisp pixel border (gilded inner rule on dark collector editions)
		g2.setColor(tier.getBorderColor());
		g2.setStroke(new BasicStroke(2f));
		g2.drawRect(ox + 2, oy + 2, pw - 4, ph - 6);
		Color innerRuleCol = tier.isDarkEdition()
			? (tier == DropTier.PET_UNTRADEABLE ? new Color(0xEA, 0xB3, 0x08, 180) : liveGlow)
			: new Color(30, 22, 12, 115);
		g2.setColor(innerRuleCol);
		g2.setStroke(new BasicStroke(1f));
		g2.drawRect(ox + 6, oy + 6, pw - 12, ph - 14);

		// Diagonal metallic foil shimmer sweep for Legendary / Mythic / Pet / Double
		if (tier.isShimmer() || isDouble)
		{
			Shape prevClip = g2.getClip();
			g2.clipRect(ox + 4, oy + 4, pw - 8, ph - 10);
			int sweepX = ox + (int) ((now * 0.28) % (pw + 220)) - 110;
			Color midShine = tier.isDarkEdition()
				? new Color(254, 240, 138, 42)
				: new Color(255, 255, 255, 72);
			g2.setPaint(new GradientPaint(
				sweepX - 45, oy, new Color(255, 255, 255, 0),
				sweepX, oy + ph / 2f, midShine,
				true
			));
			Polygon beam = new Polygon(
				new int[]{sweepX - 35, sweepX + 20, sweepX + 65, sweepX + 10},
				new int[]{oy, oy, oy + ph, oy + ph},
				4
			);
			g2.fillPolygon(beam);
			g2.setClip(prevClip);
		}

		// Fonts (Authentic OSRS RuneLite pixel fonts!)
		Font fMasthead = FontManager.getRunescapeBoldFont().deriveFont(Font.BOLD, 22f);
		Font fHeadline = FontManager.getRunescapeBoldFont().deriveFont(Font.BOLD, 15f);
		Font fBold = FontManager.getRunescapeBoldFont();
		Font fRegular = FontManager.getRunescapeFont();
		Font fSmall = FontManager.getRunescapeSmallFont();

		int yCur = oy + 10;

		// Top EXTRA banner strip (rich jewel-tone banner with champagne-gold foil lettering)
		if (tier.getEditionBanner() != null || isDouble)
		{
			g2.setColor(isDouble ? new Color(0x88, 0x13, 0x37) : (tier.isDarkEdition() ? tier.getAccent() : tier.getBorderColor()));
			g2.fillRect(ox + 8, yCur, pw - 16, 15);
			g2.setColor(new Color(0xFE, 0xF0, 0x8A));
			g2.setFont(fSmall);
			String bannerTxt = isDouble
				? "★ EXTRA! EXTRA! DOUBLE JACKPOT SPECIAL EDITION ★"
				: tier.getEditionBanner();
			drawCenteredString(g2, bannerTxt, 0, yCur + 11);
			yCur += 17;
		}

		// Masthead: THE VARROCK HERALD
		g2.setFont(fMasthead);
		g2.setColor(tier.getInkMain());
		String mastheadTitle = "THE VARROCK HERALD";
		int mastW = g2.getFontMetrics().stringWidth(mastheadTitle);
		drawCenteredString(g2, mastheadTitle, 0, yCur + 19);

		g2.setFont(fSmall);
		g2.setColor(tier.getInkMuted());
		int earMaxW = Math.max(48, (pw - mastW) / 2 - 18);
		String dateStamp = formatMastheadDate(edition.getTimestamp(), config.mastheadDateFormat());
		if (dateStamp != null)
		{
			g2.drawString(ellipsize(g2, "#" + edition.getIssueNumber(), earMaxW), ox + 12, yCur + 10);
			g2.drawString(ellipsize(g2, dateStamp, earMaxW), ox + 12, yCur + 21);
			drawRightString(g2, "50 GP", ox + pw - 12, yCur + 10);
			drawRightString(g2, "5TH AGE", ox + pw - 12, yCur + 21);
		}
		else
		{
			g2.drawString(ellipsize(g2, "#" + edition.getIssueNumber(), earMaxW), ox + 12, yCur + 16);
			drawRightString(g2, "50 GP • 5TH AGE", ox + pw - 12, yCur + 16);
		}

		// Double horizontal ink rules
		int ruleY = yCur + 25;
		g2.setColor(tier.isDarkEdition()
			? (tier == DropTier.PET_UNTRADEABLE ? new Color(0xEA, 0xB3, 0x08) : liveGlow)
			: tier.getInkMain());
		g2.fillRect(ox + 10, ruleY, pw - 20, 2);
		g2.fillRect(ox + 10, ruleY + 3, pw - 20, 1);

		// Screaming full-width headline featuring the player!
		int headY = ruleY + 18;
		g2.setFont(fHeadline);
		Color headlineColor = isDouble
			? (tier.isDarkEdition() ? new Color(0xFD, 0xE0, 0x47) : tier.getAccent())
			: (tier.isDarkEdition() ? liveGlow : tier.getAccent());
		g2.setColor(headlineColor);
		String trimmedHead = ellipsize(g2, edition.getHeadline(), pw - 26);
		drawCenteredString(g2, trimmedHead, 0, headY);

		g2.setColor(tier.isDarkEdition() ? new Color(255, 240, 200, 56) : new Color(30, 22, 12, 72));
		g2.fillRect(ox + 10, headY + 6, pw - 20, 1);

		// Natural 2-column newspaper front-page layout (Big Unboxed Hero Left + Wide Editorial Story Right)
		int bodyY = headY + 10;
		int bodyH = (oy + ph - 22) - bodyY;

		if (isDouble)
		{
			renderDoubleBody(g2, edition, tier, ox, pw, bodyY, bodyH, now, fBold, fRegular, fSmall);
		}
		else
		{
			renderSingleBody(g2, edition, tier, ox, pw, bodyY, bodyH, now, fBold, fRegular, fSmall);
		}

		// Bottom ticker bar (safe max-width keeps ticker cleanly away from bottom-right wax seal)
		int footY = oy + ph - 17;
		g2.setColor(tier.isDarkEdition() ? new Color(255, 240, 200, 30) : new Color(30, 22, 12, 30));
		g2.fillRect(ox + 10, footY - 3, pw - 20, 13);
		g2.setFont(fSmall);
		g2.setColor(tier.getInkMuted());
		drawCenteredString(g2, ellipsize(g2, edition.getTickerText(), pw - 108), 0, footY + 7);

		// Bottom-right corner seal: quiet printed editorial rubber ink stamp for Rare, delayed wax seal SLAM for Epic+ / Pet / Double!
		if (!hasWaxSeal)
		{
			drawRareInkStamp(g2, ox + pw - 42, oy + ph - 27, fSmall);
		}
		else if (config.enableWaxSeal() && elapsed >= stampMs)
		{
			double st = Math.min(1.0, (elapsed - stampMs) / 140.0);
			double sScale = 2.3 - 1.3 * (1.0 - Math.pow(1.0 - st, 3.0));
			BufferedImage sealImg = (tier.isEmeraldSeal() && !isDouble) ? emeraldSeal : crimsonSeal;
			int sx = ox + pw - 26;
			int sy = oy + ph - 28;

			if (sealImg != null)
			{
				AffineTransform beforeSeal = g2.getTransform();
				g2.translate(sx, sy);
				g2.rotate(0.14);
				g2.scale(sScale, sScale);
				g2.drawImage(sealImg, -26, -26, 52, 52, null);
				g2.setTransform(beforeSeal);
			}
		}

		// Top-left corner pinned badge for Wish List items (mirrors top-right NEW CLOG badge!)
		if (edition.isWishListed() && elapsed >= landMs)
		{
			double badgeT = Math.min(1.0, (elapsed - landMs) / 180.0);
			double badgeScale = 1.35 - 0.35 * (1.0 - Math.pow(1.0 - badgeT, 3.0));
			AffineTransform beforeTag = g2.getTransform();
			g2.translate(ox + 44, oy - 1);
			g2.rotate(-0.05);
			g2.scale(badgeScale, badgeScale);
			g2.setColor(new Color(0, 0, 0, 105));
			g2.fillRect(-41, -6, 86, 16);
			g2.setColor(new Color(0x1E, 0x3A, 0x8A));
			g2.fillRect(-43, -8, 86, 16);
			g2.setColor(new Color(0xFD, 0xE0, 0x47));
			g2.setStroke(new BasicStroke(1.5f));
			g2.drawRect(-43, -8, 86, 16);
			g2.setFont(fSmall);
			drawCenteredString(g2, "★ WISH LIST!", 0, 4);
			g2.setTransform(beforeTag);
		}

		// Top-right corner pinned badge for New Collection Log (never covers wax seal or ticker!)
		if (edition.isNewCollectionLog() && elapsed >= landMs)
		{
			double badgeT = Math.min(1.0, (elapsed - landMs) / 180.0);
			double badgeScale = 1.35 - 0.35 * (1.0 - Math.pow(1.0 - badgeT, 3.0));
			AffineTransform beforeTag = g2.getTransform();
			g2.translate(ox + pw - 42, oy - 1);
			g2.rotate(0.05);
			g2.scale(badgeScale, badgeScale);
			g2.setColor(new Color(0, 0, 0, 105));
			g2.fillRect(-40, -6, 84, 16);
			g2.setColor(new Color(0x88, 0x13, 0x37));
			g2.fillRect(-42, -8, 84, 16);
			g2.setColor(new Color(0xFD, 0xE0, 0x47));
			g2.setStroke(new BasicStroke(1.5f));
			g2.drawRect(-42, -8, 84, 16);
			g2.setFont(fSmall);
			drawCenteredString(g2, "★ NEW CLOG!", 0, 4);
			g2.setTransform(beforeTag);
		}

		// Restore transform, composite, and default pixel hints before drawing optional 1:1 queue pill
		g2.setTransform(savedTx);
		g2.setComposite(savedComp);
		if (useScaledCrispHints)
		{
			g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_OFF);
			g2.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS, RenderingHints.VALUE_FRACTIONALMETRICS_OFF);
			g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_OFF);
			g2.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);
		}

		if (!dismissing && queuedCount > 0 && nextQueued != null)
		{
			float pillAlpha = Math.max(0.0f, Math.min(1.0f, exitAlpha * hoverAlpha));
			if (pillAlpha > 0.02f)
			{
				g2.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, pillAlpha));
				int pillY = layout.queueAbove
					? Math.max(6, (int) (cy - (ph * effectiveScale) / 2.0 - 26))
					: (int) (cy + (ph * effectiveScale) / 2.0 + 16);
				drawQueuePill(g2, cx, pillY, queuedCount, nextQueued, progress);
				g2.setComposite(savedComp);
			}
		}
	}

	private Rectangle getVisibleWidgetBounds(int componentId)
	{
		try
		{
			Widget w = client.getWidget(componentId);
			if (w == null || w.isHidden())
			{
				return null;
			}
			Rectangle bounds = w.getBounds();
			if (bounds == null || bounds.width <= 0 || bounds.height <= 0)
			{
				return null;
			}
			return bounds;
		}
		catch (Exception ex)
		{
			return null;
		}
	}

	static LayoutBox computeLayout(
		Placement placement,
		int pw,
		int ph,
		double userScale,
		int topOffsetPx,
		int vw,
		int vh,
		int cw,
		int ch,
		Rectangle chatAreaBounds,
		Rectangle chatControlsBounds
	)
	{
		if (placement == null || placement == Placement.TOP_CENTER)
		{
			int cx = vw / 2;
			int cy = topOffsetPx + (int) Math.round((ph * userScale) / 2.0);
			return new LayoutBox(cx, cy, userScale, false, false);
		}

		boolean hasChatArea = chatAreaBounds != null && chatAreaBounds.width > 100 && chatAreaBounds.height > 40;
		boolean hasControls = chatControlsBounds != null && chatControlsBounds.width > 100 && chatControlsBounds.height > 8;

		if (placement == Placement.OVER_CHATBOX && hasChatArea)
		{
			double maxWScale = (chatAreaBounds.width - 12.0) / pw;
			double maxHScale = (chatAreaBounds.height + 16.0) / ph;
			double scale = Math.max(0.55, Math.min(userScale, Math.min(maxWScale, maxHScale)));
			int halfW = (int) Math.ceil((pw * scale) / 2.0);
			int halfH = (int) Math.ceil((ph * scale) / 2.0);
			int cx = clampInt(chatAreaBounds.x + chatAreaBounds.width / 2, halfW + 6, Math.max(halfW + 6, cw - halfW - 6));
			int cy = clampInt(chatAreaBounds.y + chatAreaBounds.height / 2, halfH + 6, Math.max(halfH + 6, ch - halfH - 6));
			return new LayoutBox(cx, cy, scale, true, true);
		}

		// ABOVE_CHATBOX (and fallback when chatbox is collapsed in Resizable Modern)
		int anchorLeft;
		int anchorTop;
		int anchorWidth;
		if (hasChatArea)
		{
			anchorLeft = chatAreaBounds.x;
			anchorTop = chatAreaBounds.y;
			anchorWidth = chatAreaBounds.width;
		}
		else if (hasControls)
		{
			anchorLeft = chatControlsBounds.x;
			anchorTop = chatControlsBounds.y;
			anchorWidth = chatControlsBounds.width;
		}
		else
		{
			anchorLeft = 0;
			anchorTop = Math.max(0, ch - 165);
			anchorWidth = Math.min(519, cw);
		}

		double availW = Math.max(240.0, Math.min(cw - 16.0, Math.max(anchorWidth, pw + 16.0)));
		double availH = Math.max(125.0, anchorTop - 16.0);
		double fitScale = Math.min(availW / pw, availH / ph);
		double scale = Math.max(0.55, Math.min(userScale, fitScale));

		int halfW = (int) Math.ceil((pw * scale) / 2.0);
		int halfH = (int) Math.ceil((ph * scale) / 2.0);
		int targetCx = anchorLeft + 10 + halfW;
		int targetCy = anchorTop - 10 - halfH;
		int cx = clampInt(targetCx, halfW + 6, Math.max(halfW + 6, cw - halfW - 6));
		int cy = clampInt(targetCy, halfH + 6, Math.max(halfH + 6, ch - halfH - 6));
		return new LayoutBox(cx, cy, scale, true, true);
	}

	private static int clampInt(int value, int min, int max)
	{
		return Math.max(min, Math.min(max, value));
	}

	static final class LayoutBox
	{
		final int cx;
		final int cy;
		final double scale;
		final boolean queueAbove;
		final boolean compactWilderness;

		LayoutBox(int cx, int cy, double scale, boolean queueAbove, boolean compactWilderness)
		{
			this.cx = cx;
			this.cy = cy;
			this.scale = scale;
			this.queueAbove = queueAbove;
			this.compactWilderness = compactWilderness;
		}
	}

	private void renderSingleBody(
		Graphics2D g2,
		HeraldEdition edition,
		DropTier tier,
		int ox,
		int pw,
		int bodyY,
		int bodyH,
		long now,
		Font fBold,
		Font fRegular,
		Font fSmall
	)
	{
		HeraldEdition.FeaturedDrop drop = edition.getDrops().get(0);

		// Left Hero Column (wide & tall, NO cramped box!) | Right Editorial Lead Story Column
		int leftColX = ox + 10;
		int leftColW = 130;
		int dividerX = leftColX + leftColW + 6;
		int rightX = dividerX + 10;
		int rightW = (ox + pw - 12) - rightX;

		// Subtle vertical newspaper column rule
		g2.setColor(tier.isDarkEdition() ? new Color(255, 240, 200, 52) : new Color(30, 22, 12, 66));
		g2.fillRect(dividerX, bodyY + 2, 1, bodyH - 4);

		// LEFT: Large unboxed 3D character cutout + Player Name (with native Ironman icon only if Ironman)
		drawUnboxedProtagonist(g2, leftColX, bodyY, leftColW, bodyH, edition, tier, now, fBold);

		// RIGHT TOP: Editorial Drop Callout (Unboxed Glowing Item Sprite + Full Untruncated Name + Value + Source/KC)
		int itemRowY = bodyY + 2;
		int iconSize = 48;
		drawUnboxedLootIcon(g2, rightX, itemRowY, iconSize, 44, drop, now);

		int infoX = rightX + iconSize + 8;
		int infoW = rightW - iconSize - 8;

		String qtyPrefix = drop.getQuantity() > 1 ? drop.getQuantity() + "x " : "";
		String fullItemName = qtyPrefix + drop.getItemName();

		// Fit item name cleanly with ZERO truncation for normal lengths (auto-step down only for extreme lengths)
		Font itemFont = fBold.deriveFont(Font.BOLD, 15f);
		g2.setFont(itemFont);
		if (g2.getFontMetrics().stringWidth(fullItemName) > infoW)
		{
			itemFont = fBold.deriveFont(Font.BOLD, 13f);
			g2.setFont(itemFont);
		}
		if (g2.getFontMetrics().stringWidth(fullItemName) > infoW)
		{
			itemFont = fRegular;
			g2.setFont(itemFont);
		}
		g2.setColor(tier.getInkMain());
		g2.drawString(ellipsize(g2, fullItemName, infoW), infoX, itemRowY + 13);

		// Line 2: Value + Drop Rate (ellipsized safely so long untradeable labels never overflow right border)
		g2.setFont(fBold);
		String valStr = HeraldEdition.formatDropValue(drop);
		g2.setColor(tier.isDarkEdition() ? tier.getGlow() : tier.getAccent());
		g2.drawString(valStr, infoX, itemRowY + 27);
		if (drop.getDropRate() != null && !drop.getDropRate().isBlank())
		{
			int valW = g2.getFontMetrics().stringWidth(valStr);
			int remW = infoW - valW - 2;
			if (remW > 30)
			{
				g2.setFont(fSmall);
				g2.setColor(tier.getInkMuted());
				String rateText = " • Rate: " + drop.getDropRate();
				if (g2.getFontMetrics().stringWidth(rateText) > remW)
				{
					rateText = " • " + drop.getDropRate();
				}
				g2.drawString(ellipsize(g2, rateText, remW), infoX + valW + 2, itemRowY + 27);
			}
		}

		// Line 3: Source + Full KC (plenty of room, never truncated!)
		g2.setFont(fSmall);
		g2.setColor(tier.getInkMuted());
		String srcKc = edition.getSourceName()
			+ (edition.getKillCount() > 0 ? String.format(Locale.US, " • KC %,d", edition.getKillCount()) : "");
		g2.drawString(ellipsize(g2, srcKc, infoW), infoX, itemRowY + 41);

		// Thin horizontal newspaper sub-rule separating item header from article copy
		int ruleY = itemRowY + 47;
		g2.setColor(tier.isDarkEdition() ? new Color(255, 240, 200, 48) : new Color(30, 22, 12, 58));
		g2.fillRect(rightX, ruleY, rightW - 2, 1);

		// RIGHT BOTTOM: Curated OSRS Reporter Copy + Rotating NPC Quote (leaves clean corner for wax seal!)
		g2.setFont(fRegular);
		g2.setColor(tier.getInkMain());
		drawWrappedText(g2, edition.getLeadCopy(), rightX, ruleY + 16, rightW - 36, 15, 3);

		g2.setFont(fSmall);
		g2.setColor(tier.getInkMuted());
		String quote = (edition.getNpcQuote() != null && !edition.getNpcQuote().isBlank())
			? edition.getNpcQuote()
			: "\"Read all about it!\" - Benny";
		g2.drawString(ellipsize(g2, quote, rightW - 56), rightX, bodyY + bodyH - 4);
	}

	private void renderDoubleBody(
		Graphics2D g2,
		HeraldEdition edition,
		DropTier tier,
		int ox,
		int pw,
		int bodyY,
		int bodyH,
		long now,
		Font fBold,
		Font fRegular,
		Font fSmall
	)
	{
		// Consistent 2-column front page: Big Unboxed 3D Hero Left | Stacked Twin Loot Callouts Right!
		int leftColX = ox + 10;
		int leftColW = 132;
		int dividerX = leftColX + leftColW + 6;
		int rightX = dividerX + 10;
		int rightW = (ox + pw - 12) - rightX;

		g2.setColor(tier.isDarkEdition() ? new Color(255, 240, 200, 52) : new Color(30, 22, 12, 66));
		g2.fillRect(dividerX, bodyY + 2, 1, bodyH - 4);

		drawUnboxedProtagonist(g2, leftColX, bodyY, leftColW, bodyH, edition, tier, now, fBold);

		HeraldEdition.FeaturedDrop first = edition.getDrops().get(0);
		HeraldEdition.FeaturedDrop second = edition.getDrops().get(1);

		// Twin stacked loot rows on the right — balanced vertical spacing, full item names!
		drawDoubleLootRow(g2, rightX, bodyY + 8, rightW, first, tier, now, fBold, fRegular, fSmall);
		g2.setColor(tier.isDarkEdition() ? new Color(255, 240, 200, 40) : new Color(30, 22, 12, 48));
		g2.fillRect(rightX, bodyY + 55, rightW - 2, 1);
		drawDoubleLootRow(g2, rightX, bodyY + 61, rightW, second, tier, now, fBold, fRegular, fSmall);

		// Compact source + formatted KC footer in the right column
		g2.setFont(fSmall);
		g2.setColor(tier.getInkMuted());
		String srcLine = edition.getSourceName()
			+ (edition.getKillCount() > 0 ? String.format(Locale.US, " • KC %,d", edition.getKillCount()) : "")
			+ " — \"Double spoon!\"";
		g2.drawString(ellipsize(g2, srcLine, rightW - 50), rightX, bodyY + bodyH - 4);
	}

	private void drawDoubleLootRow(
		Graphics2D g2,
		int x,
		int y,
		int w,
		HeraldEdition.FeaturedDrop drop,
		DropTier paperTier,
		long now,
		Font fBold,
		Font fRegular,
		Font fSmall
	)
	{
		drawUnboxedLootIcon(g2, x, y, 42, 40, drop, now);
		int tx = x + 48;
		int tw = w - 50;
		String name = (drop.getQuantity() > 1 ? drop.getQuantity() + "x " : "") + drop.getItemName();

		Font itemFont = fBold.deriveFont(Font.BOLD, 14f);
		g2.setFont(itemFont);
		if (g2.getFontMetrics().stringWidth(name) > tw)
		{
			g2.setFont(fRegular);
		}
		g2.setColor(paperTier.getInkMain());
		g2.drawString(ellipsize(g2, name, tw), tx, y + 16);

		g2.setFont(fSmall);
		g2.setColor(paperTier.isDarkEdition() ? drop.getTier().getGlow() : drop.getTier().getAccent());
		String valLine = HeraldEdition.formatDropValue(drop)
			+ (drop.getDropRate() != null && !drop.getDropRate().isBlank() ? " • " + drop.getDropRate() : "");
		g2.drawString(ellipsize(g2, valLine, tw), tx, y + 32);
	}

	private void drawUnboxedLootIcon(Graphics2D g2, int x, int y, int w, int h, HeraldEdition.FeaturedDrop drop, long now)
	{
		int cx = x + w / 2;
		int cy = y + h / 2;
		Color col = drop.getTier().isPrismatic()
			? breathingGoldLeaf(now)
			: drop.getTier().getGlow();

		// Silky feathered radial halo (strictly reaches 0 alpha inside draw bounds, zero hard oval edge!)
		float haloR = Math.min(w, h) * 0.58f;
		int haloSpan = (int) Math.ceil(haloR * 2.0f) + 2;
		RadialGradientPaint halo = new RadialGradientPaint(
			new Point2D.Float(cx, cy),
			haloR,
			new float[]{0f, 0.35f, 0.70f, 1f},
			new Color[]{
				new Color(col.getRed(), col.getGreen(), col.getBlue(), 96),
				new Color(col.getRed(), col.getGreen(), col.getBlue(), 44),
				new Color(col.getRed(), col.getGreen(), col.getBlue(), 10),
				new Color(col.getRed(), col.getGreen(), col.getBlue(), 0)
			}
		);
		g2.setPaint(halo);
		g2.fillRect(cx - haloSpan / 2, cy - haloSpan / 2, haloSpan, haloSpan);

		int bob = (int) Math.round(Math.sin(now / 190.0) * 2.0);
		AsyncBufferedImage itemImg = drop.getItemId() > 0
			? itemManager.getImage(drop.getItemId(), drop.getQuantity(), false)
			: null;
		if (itemImg != null && itemImg.getWidth() > 0)
		{
			int drawW = Math.min(w, (int) Math.round(itemImg.getWidth() * 1.25));
			int drawH = Math.min(h, (int) Math.round(itemImg.getHeight() * 1.25));

			// Feathered radial ground shadow synced subtly with bob (zero hard ellipse edge)
			double bobNorm = (bob + 2.0) / 4.0;
			float shRx = (float) Math.max(8.0, drawW * (0.36 + 0.08 * bobNorm));
			int shAlpha = drop.getTier().isDarkEdition() ? (int) Math.round(68 + 24 * bobNorm) : (int) Math.round(32 + 16 * bobNorm);
			AffineTransform beforeShadow = g2.getTransform();
			g2.translate(cx, cy + drawH / 2.0 + 1.0);
			g2.scale(1.0, 0.28);
			RadialGradientPaint shadowPaint = new RadialGradientPaint(
				new Point2D.Float(0f, 0f),
				shRx,
				new float[]{0f, 0.55f, 1f},
				new Color[]{
					new Color(12, 8, 4, shAlpha),
					new Color(12, 8, 4, shAlpha / 3),
					new Color(12, 8, 4, 0)
				}
			);
			g2.setPaint(shadowPaint);
			int sSpan = (int) Math.ceil(shRx * 2.0f) + 2;
			g2.fillRect(-sSpan / 2, -sSpan / 2, sSpan, sSpan);
			g2.setTransform(beforeShadow);

			g2.drawImage(itemImg, cx - drawW / 2, cy - drawH / 2 + bob, drawW, drawH, null);
		}
	}

	private void drawUnboxedProtagonist(
		Graphics2D g2,
		int x,
		int y,
		int w,
		int h,
		HeraldEdition edition,
		DropTier tier,
		long now,
		Font fBold
	)
	{
		int cx = x + w / 2;
		int captionH = 24;
		int artH = h - captionH;
		int artCenterY = y + artH / 2 - 2;

		// Silky feathered vintage aura behind character cutout (never clipped by a smaller oval!)
		Color glow = tier.getGlow();
		float auraR = Math.min(w, artH) * 0.54f;
		int auraSpan = (int) Math.ceil(auraR * 2.0f) + 2;
		int peakAlpha = tier.isDarkEdition() ? 78 : 52;
		RadialGradientPaint aura = new RadialGradientPaint(
			new Point2D.Float(cx, artCenterY),
			auraR,
			new float[]{0f, 0.38f, 0.72f, 1f},
			new Color[]{
				new Color(glow.getRed(), glow.getGreen(), glow.getBlue(), peakAlpha),
				new Color(glow.getRed(), glow.getGreen(), glow.getBlue(), peakAlpha / 2),
				new Color(glow.getRed(), glow.getGreen(), glow.getBlue(), Math.max(6, peakAlpha / 7)),
				new Color(glow.getRed(), glow.getGreen(), glow.getBlue(), 0)
			}
		);
		g2.setPaint(aura);
		g2.fillRect(cx - auraSpan / 2, artCenterY - auraSpan / 2, auraSpan, auraSpan);

		BufferedImage livePortrait = edition.getPortraitSnapshot();
		if (livePortrait != null)
		{
			// Crisp BILINEAR downscale of high-res 240x280 outlined portrait (sharp, zero bicubic blur!)
			Object prevInterp = g2.getRenderingHint(RenderingHints.KEY_INTERPOLATION);
			g2.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);

			int drawH = artH + 14;
			int drawW = (int) Math.round(drawH * ((double) livePortrait.getWidth() / Math.max(1, livePortrait.getHeight())));
			int drawX = cx - drawW / 2 + edition.getPortraitOffsetX();
			// Lift portrait 5px above the name caption so feathered bottom fades cleanly into parchment with airy gap!
			int drawY = (y + artH - 3) - drawH + edition.getPortraitOffsetY();
			Shape prevClip = g2.getClip();
			g2.clipRect(x - 2, y - 4, w + 4, artH + 4);
			g2.drawImage(livePortrait, drawX, drawY, drawW, drawH, null);
			g2.setClip(prevClip);

			g2.setRenderingHint(
				RenderingHints.KEY_INTERPOLATION,
				prevInterp != null ? prevInterp : RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR
			);
		}
		else
		{
			// Classic pixel adventurer bust fallback (also unboxed!)
			drawFallbackPixelHero(g2, cx, artCenterY + 6, edition.getAccountType());
		}

		// Clean bottom caption ribbon for Player Name (+ native OSRS Ironman icon ONLY for Ironman accounts!)
		int nameY = y + h - 4;
		g2.setFont(fBold);
		String pName = ellipsize(g2, edition.getPlayerName(), w - 18);
		int nameW = g2.getFontMetrics().stringWidth(pName);

		BufferedImage ironIcon = getNativeIronmanIcon(edition.getAccountType());
		if (ironIcon != null)
		{
			int iconW = ironIcon.getWidth();
			int iconH = ironIcon.getHeight();
			int totalW = iconW + 3 + nameW;
			int startX = cx - totalW / 2;
			g2.drawImage(ironIcon, startX, nameY - iconH + 1, null);
			g2.setColor(tier.getInkMain());
			g2.drawString(pName, startX + iconW + 3, nameY);
		}
		else
		{
			// Non-Ironman (Main): NO icon/dot at all — just clean name!
			g2.setColor(tier.getInkMain());
			drawCenteredString(g2, pName, cx, nameY);
		}
	}

	private void drawFallbackPixelHero(Graphics2D g2, int cx, int cy, int acctType)
	{
		AffineTransform prev = g2.getTransform();
		g2.translate(cx, cy);
		g2.scale(1.45, 1.45);

		Color capeCol = acctType == 3 || acctType == 5
			? new Color(0x99, 0x1B, 0x1B)
			: (acctType == 1 || acctType == 2 ? new Color(0x4B, 0x55, 0x63) : new Color(0x78, 0x35, 0x0F));
		g2.setColor(capeCol);
		g2.fillRect(-18, 8, 36, 16);
		g2.setColor(new Color(0xD9, 0x77, 0x06));
		g2.fillRect(-14, 10, 28, 4);

		g2.setColor(new Color(0xE6, 0xB8, 0x8A));
		g2.fillRect(-9, -12, 18, 19);
		g2.setColor(new Color(0x1A, 0x12, 0x0B));
		g2.fillRect(-5, -4, 3, 3);
		g2.fillRect(2, -4, 3, 3);
		g2.fillRect(-3, 2, 6, 2);

		Color helmCol = (acctType == 3 || acctType == 5)
			? new Color(0xB9, 0x1C, 0x1C)
			: (acctType >= 4 ? new Color(0x02, 0x84, 0xC7) : new Color(0xCB, 0xD5, 0xE1));
		g2.setColor(helmCol);
		g2.fillRect(-11, -18, 22, 11);
		g2.fillRect(-11, -7, 4, 9);
		g2.fillRect(7, -7, 4, 9);
		g2.setColor(new Color(0xFA, 0xCC, 0x15));
		g2.fillRect(-11, -11, 22, 2);
		g2.fillRect(-2, -20, 4, 12);
		g2.setColor(new Color(0xF8, 0xFA, 0xFC));
		g2.fillRect(-16, -21, 5, 8);
		g2.fillRect(11, -21, 5, 8);

		g2.setTransform(prev);
	}

	/**
	 * Fetches the exact native OSRS Ironman/HCIM/UIM/GIM helmet icon from {@link Client#getModIcons()}.
	 * Returns {@code null} for regular (non-Ironman) accounts so no badge is drawn.
	 */
	private BufferedImage getNativeIronmanIcon(int acctType)
	{
		if (acctType <= 0)
		{
			return null;
		}
		BufferedImage cached = modIconCache.get(acctType);
		if (cached != null)
		{
			return cached;
		}
		IconID iconId;
		switch (acctType)
		{
			case 1:
				iconId = IconID.IRONMAN;
				break;
			case 2:
				iconId = IconID.ULTIMATE_IRONMAN;
				break;
			case 3:
				iconId = IconID.HARDCORE_IRONMAN;
				break;
			case 4:
				iconId = IconID.GROUP_IRONMAN;
				break;
			case 5:
				iconId = IconID.HARDCORE_GROUP_IRONMAN;
				break;
			case 6:
				iconId = IconID.UNRANKED_GROUP_IRONMAN;
				break;
			default:
				return null;
		}
		try
		{
			IndexedSprite[] modIcons = client.getModIcons();
			int idx = iconId.getIndex();
			if (modIcons == null || idx < 0 || idx >= modIcons.length || modIcons[idx] == null)
			{
				return null;
			}
			BufferedImage converted = indexedSpriteToImage(modIcons[idx]);
			if (converted != null)
			{
				modIconCache.put(acctType, converted);
			}
			return converted;
		}
		catch (Exception ex)
		{
			log.debug("Could not fetch native OSRS modIcon for accountType {}", acctType, ex);
			return null;
		}
	}

	private static BufferedImage indexedSpriteToImage(IndexedSprite sprite)
	{
		int w = sprite.getWidth();
		int h = sprite.getHeight();
		byte[] pixels = sprite.getPixels();
		int[] palette = sprite.getPalette();
		if (w <= 0 || h <= 0 || pixels == null || palette == null)
		{
			return null;
		}
		BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
		int[] argb = new int[w * h];
		for (int i = 0; i < argb.length && i < pixels.length; i++)
		{
			int pIdx = pixels[i] & 0xFF;
			if (pIdx != 0 && pIdx < palette.length)
			{
				argb[i] = 0xFF000000 | (palette[pIdx] & 0x00FFFFFF);
			}
		}
		img.setRGB(0, 0, w, h, argb, 0, w);
		return img;
	}

	private void drawQueuePill(Graphics2D g2, int cx, int y, int count, HeraldEdition next, double progress)
	{
		int qw = 250;
		int qh = 20;
		Color accent = next.getPrimaryTier().getGlow();
		g2.setColor(new Color(18, 14, 10, 225));
		g2.fillRect(cx - qw / 2, y, qw, qh);
		g2.setColor(new Color(accent.getRed(), accent.getGreen(), accent.getBlue(), 70));
		g2.fillRect(cx - qw / 2 + 1, y + 1, (int) ((qw - 2) * (1.0 - progress)), qh - 2);
		g2.setColor(accent);
		g2.setStroke(new BasicStroke(1.2f));
		g2.drawRect(cx - qw / 2, y, qw, qh);

		g2.setFont(FontManager.getRunescapeSmallFont());
		g2.setColor(new Color(0xFE, 0xF3, 0xC7));
		String nextName = next.getDrops().isEmpty() ? "Drop" : next.getDrops().get(0).getItemName();
		drawCenteredString(g2, "Next (+" + count + "): " + ellipsize(g2, nextName, qw - 80), cx, y + 14);
	}

	// ========================
	// PARTICLES
	// ========================

	private void spawnFirework(int x, int y, DropTier tier)
	{
		float baseHue = tier == DropTier.PET_UNTRADEABLE ? 0.42f
			: tier == DropTier.LEGENDARY ? 0.12f
			: tier == DropTier.EPIC ? 0.77f
			: rng.nextFloat();

		for (int i = 0; i < 32; i++)
		{
			double a = (Math.PI * 2.0 * i) / 32.0 + (rng.nextDouble() - 0.5) * 0.12;
			double s = 1.6 + rng.nextDouble() * 3.8;
			Color c;
			if (tier.isPrismatic())
			{
				// Royal collector fireworks: burnished gold leaf, crimson velvet, and champagne ivory sparks
				int pick = i % 3;
				if (pick == 0)
				{
					c = new Color(0xFB, 0xBF, 0x24);
				}
				else if (pick == 1)
				{
					c = new Color(0xE1, 0x1D, 0x48);
				}
				else
				{
					c = new Color(0xFE, 0xF0, 0x8A);
				}
			}
			else
			{
				float h = (baseHue + (rng.nextFloat() - 0.5f) * 0.08f + 1.0f) % 1.0f;
				c = Color.getHSBColor(h, 0.88f, 0.96f);
			}
			fireworks.add(new FireworkParticle(x, y, Math.cos(a) * s, Math.sin(a) * s, c, 3 + rng.nextInt(3), 1.0f, 0.015f + rng.nextFloat() * 0.01f));
		}
	}

	private static long landingDurationFor(DropTier tier, boolean isDouble)
	{
		if (isDouble || tier == DropTier.MYTHIC)
		{
			return 440L;
		}
		if (tier == DropTier.PET_UNTRADEABLE)
		{
			return 500L;
		}
		if (tier == DropTier.LEGENDARY)
		{
			return 380L;
		}
		if (tier == DropTier.EPIC)
		{
			return 350L;
		}
		return 280L;
	}

	private static long stampDelayFor(DropTier tier, boolean isDouble)
	{
		if (isDouble || tier == DropTier.MYTHIC)
		{
			return 840L;
		}
		if (tier == DropTier.PET_UNTRADEABLE)
		{
			return 820L;
		}
		if (tier == DropTier.LEGENDARY)
		{
			return 740L;
		}
		return 680L;
	}

	private static double stampJoltFor(DropTier tier, boolean isDouble)
	{
		if (isDouble || tier == DropTier.MYTHIC)
		{
			return 6.2;
		}
		if (tier == DropTier.PET_UNTRADEABLE)
		{
			return 4.2;
		}
		if (tier == DropTier.LEGENDARY)
		{
			return 4.0;
		}
		return 1.8;
	}

	/**
	 * Quiet printed editorial rubber ink stamp for Rare (100k+) editions (already inked on the paper, no slam/shake).
	 */
	private void drawRareInkStamp(Graphics2D g2, int sx, int sy, Font fSmall)
	{
		AffineTransform before = g2.getTransform();
		g2.translate(sx, sy);
		g2.rotate(-0.16);

		g2.setColor(new Color(0x1D, 0x4E, 0xD8, 155));
		g2.setStroke(new BasicStroke(1.6f));
		g2.drawRect(-31, -12, 62, 24);
		g2.setColor(new Color(0x1D, 0x4E, 0xD8, 110));
		g2.setStroke(new BasicStroke(0.9f));
		g2.drawRect(-28, -9, 56, 18);

		g2.setFont(fSmall);
		g2.setColor(new Color(0x1E, 0x3A, 0x8A, 185));
		drawCenteredString(g2, "VERIFIED", 0, -1);
		g2.setColor(new Color(0x1D, 0x4E, 0xD8, 150));
		drawCenteredString(g2, "RARE FIND", 0, 8);

		g2.setTransform(before);
	}

	private static Color breathingGoldLeaf(long now)
	{
		double t = 0.5 + 0.5 * Math.sin(now / 340.0);
		int r = (int) Math.round(234 + (254 - 234) * t);
		int g = (int) Math.round(179 + (240 - 179) * t);
		int b = (int) Math.round(8 + (138 - 8) * t);
		return new Color(r, g, b);
	}

	private void spawnCoins(int cx, int cy, int count)
	{
		for (int i = 0; i < count; i++)
		{
			int side = rng.nextBoolean() ? 1 : -1;
			coins.add(new CoinParticle(
				cx + side * (160 + rng.nextInt(80)),
				cy + rng.nextInt(80) - 40,
				side * (1.2 + rng.nextDouble() * 3.4),
				-2.4 - rng.nextDouble() * 4.4,
				rng.nextDouble() * Math.PI * 2.0,
				0.16 + rng.nextDouble() * 0.2,
				4.0 + rng.nextDouble() * 2.5,
				1.0f,
				0.008f + rng.nextFloat() * 0.006f
			));
		}
	}

	private void spawnWaxPuff(int x, int y, Color col)
	{
		for (int i = 0; i < 16; i++)
		{
			double a = (Math.PI * 2.0 * i) / 16.0 + rng.nextDouble() * 0.2;
			double s = 1.4 + rng.nextDouble() * 3.2;
			waxPuffs.add(new WaxParticle(x, y, Math.cos(a) * s, Math.sin(a) * s, col, 3, 1.0f, 0.04f));
		}
	}

	private void updateAndDrawFireworks(Graphics2D g2, float step)
	{
		Iterator<FireworkParticle> it = fireworks.iterator();
		while (it.hasNext())
		{
			FireworkParticle p = it.next();
			p.x += p.vx * step;
			p.y += p.vy * step;
			p.vy += 0.05 * step;
			p.vx *= Math.pow(0.985, step);
			p.life -= p.decay * step;
			if (p.life <= 0f)
			{
				it.remove();
				continue;
			}
			g2.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, Math.max(0f, Math.min(1f, p.life))));
			g2.setColor(p.color);
			g2.fillRect((int) p.x, (int) p.y, p.size, p.size);
		}
		g2.setComposite(AlphaComposite.SrcOver);
	}

	private void updateAndDrawCoins(Graphics2D g2, float step, int vh)
	{
		Iterator<CoinParticle> it = coins.iterator();
		while (it.hasNext())
		{
			CoinParticle c = it.next();
			c.x += c.vx * step;
			c.y += c.vy * step;
			c.vy += 0.13 * step;
			c.spin += c.vspin * step;
			c.life -= c.decay * step;
			if (c.life <= 0f || c.y > vh + 20)
			{
				it.remove();
				continue;
			}
			float alpha = Math.min(1f, c.life * 1.3f);
			g2.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, alpha));
			double rx = Math.max(1.5, c.size * Math.abs(Math.cos(c.spin)));
			Shape oval = new Ellipse2D.Double(c.x - rx, c.y - c.size, rx * 2.0, c.size * 2.0);
			g2.setColor(new Color(0xFA, 0xCC, 0x15));
			g2.fill(oval);
			g2.setColor(new Color(0x92, 0x40, 0x0E));
			g2.setStroke(new BasicStroke(1f));
			g2.draw(oval);
		}
		g2.setComposite(AlphaComposite.SrcOver);
	}

	private void updateAndDrawWaxPuffs(Graphics2D g2, float step)
	{
		Iterator<WaxParticle> it = waxPuffs.iterator();
		while (it.hasNext())
		{
			WaxParticle w = it.next();
			w.x += w.vx * step;
			w.y += w.vy * step;
			w.vx *= Math.pow(0.90, step);
			w.vy *= Math.pow(0.90, step);
			w.life -= w.decay * step;
			if (w.life <= 0f)
			{
				it.remove();
				continue;
			}
			g2.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, Math.max(0f, w.life)));
			g2.setColor(w.color);
			g2.fillRect((int) w.x, (int) w.y, w.size, w.size);
		}
		g2.setComposite(AlphaComposite.SrcOver);
	}

	// ========================
	// TEXT HELPERS
	// ========================

	private static void drawCenteredString(Graphics2D g2, String text, int cx, int y)
	{
		FontMetrics fm = g2.getFontMetrics();
		g2.drawString(text, cx - fm.stringWidth(text) / 2, y);
	}

	private static void drawRightString(Graphics2D g2, String text, int rx, int y)
	{
		FontMetrics fm = g2.getFontMetrics();
		g2.drawString(text, rx - fm.stringWidth(text), y);
	}

	private static String ellipsize(Graphics2D g2, String text, int maxW)
	{
		if (text == null)
		{
			return "";
		}
		FontMetrics fm = g2.getFontMetrics();
		if (fm.stringWidth(text) <= maxW)
		{
			return text;
		}
		String ellipsis = "...";
		int cut = text.length();
		while (cut > 1 && fm.stringWidth(text.substring(0, cut) + ellipsis) > maxW)
		{
			cut--;
		}
		return text.substring(0, cut) + ellipsis;
	}

	private static void drawWrappedText(Graphics2D g2, String text, int x, int y, int maxW, int lineH, int maxLines)
	{
		if (text == null || text.isEmpty())
		{
			return;
		}
		FontMetrics fm = g2.getFontMetrics();
		String[] words = text.split(" ");
		StringBuilder line = new StringBuilder();
		int lineIdx = 0;
		for (String word : words)
		{
			String candidate = line.length() == 0 ? word : line + " " + word;
			if (lineIdx < maxLines - 1 && fm.stringWidth(candidate) > maxW && line.length() > 0)
			{
				g2.drawString(line.toString(), x, y + lineIdx * lineH);
				line.setLength(0);
				line.append(word);
				lineIdx++;
			}
			else
			{
				line.setLength(0);
				line.append(candidate);
			}
		}
		if (line.length() > 0 && lineIdx < maxLines)
		{
			g2.drawString(ellipsize(g2, line.toString(), maxW), x, y + lineIdx * lineH);
		}
	}

	// ========================
	// INTERNAL STATE HOLDERS
	// ========================

	static String formatMastheadDate(long timestampMs, VarrockHeraldConfig.MastheadDateFormat format)
	{
		if (format == null || format == VarrockHeraldConfig.MastheadDateFormat.OFF)
		{
			return null;
		}
		long ts = timestampMs > 0L ? timestampMs : System.currentTimeMillis();
		Instant instant = Instant.ofEpochMilli(ts);
		switch (format)
		{
			case LOCAL_DATE_TIME:
				return FMT_LOCAL_DATE_TIME.format(instant.atZone(ZoneId.systemDefault()));
			case UTC_DATE_TIME:
				return FMT_UTC_DATE_TIME.format(instant.atZone(ZoneOffset.UTC));
			case DATE_ONLY:
			default:
				return FMT_DATE_ONLY.format(instant.atZone(ZoneId.systemDefault())).toUpperCase(Locale.US);
		}
	}

	private static final class ActivePress
	{
		final HeraldEdition edition;
		final long startMs;
		final long durationMs;
		final boolean allowScreenshot;
		final Placement placement;
		volatile long dismissStartMs;
		boolean landedDone;
		boolean stampDone;
		boolean screenshotDone;
		int lastFireworkWave = -1;

		ActivePress(HeraldEdition edition, long startMs, long durationMs, boolean allowScreenshot, Placement placement)
		{
			this.edition = edition;
			this.startMs = startMs;
			this.durationMs = durationMs;
			this.allowScreenshot = allowScreenshot;
			this.placement = placement != null ? placement : Placement.TOP_CENTER;
		}
	}

	private static final class FireworkParticle
	{
		double x, y, vx, vy;
		Color color;
		int size;
		float life, decay;

		FireworkParticle(double x, double y, double vx, double vy, Color color, int size, float life, float decay)
		{
			this.x = x; this.y = y; this.vx = vx; this.vy = vy;
			this.color = color; this.size = size; this.life = life; this.decay = decay;
		}
	}

	private static final class CoinParticle
	{
		double x, y, vx, vy, spin, vspin, size;
		float life, decay;

		CoinParticle(double x, double y, double vx, double vy, double spin, double vspin, double size, float life, float decay)
		{
			this.x = x; this.y = y; this.vx = vx; this.vy = vy;
			this.spin = spin; this.vspin = vspin; this.size = size;
			this.life = life; this.decay = decay;
		}
	}

	private static final class WaxParticle
	{
		double x, y, vx, vy;
		Color color;
		int size;
		float life, decay;

		WaxParticle(double x, double y, double vx, double vy, Color color, int size, float life, float decay)
		{
			this.x = x; this.y = y; this.vx = vx; this.vy = vy;
			this.color = color; this.size = size; this.life = life; this.decay = decay;
		}
	}
}
