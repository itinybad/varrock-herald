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
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.ConcurrentHashMap;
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
	private final Map<Integer, BufferedImage> modIconCache = new ConcurrentHashMap<>();

	private final Random rng = new Random();
	private final Deque<QueuedEdition> queue = new ArrayDeque<>();
	private final HeraldParticleSystem particles = new HeraldParticleSystem();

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
			particles.clear();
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

		if (current == null && particles.isEmpty())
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

			particles.updateAndDrawFireworks(g2, step);

			if (current != null)
			{
				renderActivePress(g2, current, vw, vh, cw, ch, dt, queuedCount, nextQueued);
			}
			else
			{
				hoverAlpha = 1.0f;
			}

			particles.updateAndDrawCoins(g2, step, Math.max(vh, ch));
			particles.updateAndDrawWaxPuffs(g2, step);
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
			press.placement, pw, ph, userScale, config.topOffsetPx(), vw, vh, cw, ch, chatAreaBounds, chatControlsBounds
		);
		boolean wantedPoster = edition.isWilderness() && config.wildernessWantedPoster();
		PressVisualProfile profile = PressVisualProfile.resolve(
			tier, isDouble, layout.compactWilderness, wantedPoster, crimsonSeal, emeraldSeal
		);

		updateHoverAlpha(layout.cx, layout.cy, pw, ph, layout.scale, dt);

		double progress = Math.min(1.0, (double) elapsed / totalMs);
		float exitAlpha = progress > 0.87 ? (float) Math.max(0.0, 1.0 - (progress - 0.87) / 0.13) : 1.0f;
		double enterT = Math.min(1.0, (double) elapsed / profile.landMs);
		double easeOut = 1.0 - Math.pow(1.0 - enterT, 3.0);

		triggerPressEvents(press, profile, layout, pw, ph, vw, elapsed, dismissing);

		Color liveGlow = profile.prismaticGlow ? breathingGoldLeaf(now) : tier.getGlow();
		SkinColors skin = SkinColors.resolve(tier, isDouble, wantedPoster, liveGlow);
		if (profile.screenAura)
		{
			drawScreenEdgeAura(g2, vw, vh, liveGlow, now, (float) (exitAlpha * easeOut * dismissAlpha * hoverAlpha));
		}

		AffineTransform savedTx = g2.getTransform();
		Composite savedComp = g2.getComposite();

		// When scaled away from 1:1 (e.g. <100% user scale or Over Chatbox fit), RuneScape's 1px bitmap font
		// drops strokes under ANTIALIAS_OFF + slight tilt. Switch to crisp antialiased fractional metrics & level
		// alignment so scaled editions remain sharp and fully legible, while preserving the vintage un-antialiased
		// tilted print look at native 100% scale.
		boolean useScaledCrispHints = Math.abs(layout.scale - 1.0) >= 0.01;
		if (useScaledCrispHints)
		{
			setScaledCrispHints(g2, true);
		}

		double finalTilt = useScaledCrispHints ? 0.0 : -0.012;
		EntranceTransform tx = computeEntranceTransform(profile, elapsed, enterT, easeOut, layout.scale, finalTilt, dismissing);

		float combinedAlpha = Math.max(0.0f, Math.min(1.0f, exitAlpha * tx.enterAlpha * dismissAlpha * hoverAlpha));
		g2.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, combinedAlpha));
		g2.translate(layout.cx + tx.jx, layout.cy + tx.slideY + tx.jy);
		g2.rotate(tx.angle);
		g2.scale(tx.animScale, tx.animScale);

		int ox = -pw / 2;
		int oy = -ph / 2;

		drawPaperChrome(g2, tier, profile, skin, liveGlow, ox, oy, pw, ph, elapsed, now);

		Font fMasthead = FontManager.getRunescapeBoldFont().deriveFont(Font.BOLD, 22f);
		Font fHeadline = FontManager.getRunescapeBoldFont().deriveFont(Font.BOLD, 15f);
		Font fBold = FontManager.getRunescapeBoldFont();
		Font fRegular = FontManager.getRunescapeFont();
		Font fSmall = FontManager.getRunescapeSmallFont();

		int bodyY = drawMastheadAndHeadline(g2, edition, tier, profile, skin, liveGlow, ox, oy, pw, fMasthead, fHeadline, fSmall);
		int bodyH = (oy + ph - 22) - bodyY;

		if (isDouble)
		{
			renderDoubleBody(g2, edition, tier, skin, wantedPoster, ox, pw, bodyY, bodyH, now, fBold, fRegular, fSmall);
		}
		else
		{
			renderSingleBody(g2, edition, tier, skin, wantedPoster, ox, pw, bodyY, bodyH, now, fBold, fRegular, fSmall);
		}

		// Bottom footer bar (classic newspaper grey ticker vs stark flanked Wanted Bounty notice)
		int footY = oy + ph - 17;
		if (wantedPoster)
		{
			g2.setFont(fSmall);
			String notice = ellipsize(g2, edition.getTickerText(), pw - 122);
			int noticeW = g2.getFontMetrics().stringWidth(notice);
			g2.setColor(skin.dividerCol);
			int lineY = footY + 3;
			int leftRuleEnd = -noticeW / 2 - 6;
			int rightRuleStart = noticeW / 2 + 6;
			if (leftRuleEnd > ox + 22)
			{
				g2.fillRect(ox + 22, lineY, leftRuleEnd - (ox + 22), 1);
			}
			if (ox + pw - 22 > rightRuleStart)
			{
				g2.fillRect(rightRuleStart, lineY, (ox + pw - 22) - rightRuleStart, 1);
			}
			g2.setColor(skin.inkMuted);
			drawCenteredString(g2, notice, 0, footY + 7);
		}
		else
		{
			g2.setColor(skin.tickerBg);
			g2.fillRect(ox + 10, footY - 3, pw - 20, 13);
			g2.setFont(fSmall);
			g2.setColor(skin.inkMuted);
			drawCenteredString(g2, ellipsize(g2, edition.getTickerText(), pw - 108), 0, footY + 7);
		}

		drawSealOrStamp(g2, profile, liveGlow, ox, oy, pw, ph, elapsed, fSmall);

		// Symmetrical top-left WISH LIST! and top-right NEW CLOG! pinned corner badges
		if (elapsed >= profile.landMs && (edition.isWishListed() || edition.isNewCollectionLog()))
		{
			double badgeT = Math.min(1.0, (elapsed - profile.landMs) / 180.0);
			double badgeScale = 1.35 - 0.35 * (1.0 - Math.pow(1.0 - badgeT, 3.0));
			if (edition.isWishListed())
			{
				drawCornerBadge(g2, ox + 44, oy - 1, 86, -0.05, new Color(0x1E, 0x3A, 0x8A), "★ WISH LIST!", badgeScale, fSmall);
			}
			if (edition.isNewCollectionLog())
			{
				drawCornerBadge(g2, ox + pw - 42, oy - 1, 84, 0.05, new Color(0x88, 0x13, 0x37), "★ NEW CLOG!", badgeScale, fSmall);
			}
		}

		// Restore transform, composite, and default pixel hints before drawing optional 1:1 queue pill
		g2.setTransform(savedTx);
		g2.setComposite(savedComp);
		if (useScaledCrispHints)
		{
			setScaledCrispHints(g2, false);
		}

		if (!dismissing && queuedCount > 0 && nextQueued != null)
		{
			float pillAlpha = Math.max(0.0f, Math.min(1.0f, exitAlpha * hoverAlpha));
			if (pillAlpha > 0.02f)
			{
				g2.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, pillAlpha));
				int pillY = layout.queueAbove
					? Math.max(6, (int) (layout.cy - (ph * layout.scale) / 2.0 - 26))
					: (int) (layout.cy + (ph * layout.scale) / 2.0 + 16);
				drawQueuePill(g2, layout.cx, pillY, queuedCount, nextQueued, progress);
				g2.setComposite(savedComp);
			}
		}
	}

	private void updateHoverAlpha(int cx, int cy, int pw, int ph, double effectiveScale, float dt)
	{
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
	}

	private void triggerPressEvents(
		ActivePress press,
		PressVisualProfile profile,
		LayoutBox layout,
		int pw,
		int ph,
		int vw,
		long elapsed,
		boolean dismissing
	)
	{
		if (dismissing)
		{
			return;
		}
		HeraldEdition edition = press.edition;
		DropTier tier = edition.getPrimaryTier();

		if (elapsed >= profile.landMs && !press.landedDone)
		{
			press.landedDone = true;
			if (config.enableCoinRain() && profile.coinCount > 0)
			{
				particles.spawnCoins(layout.cx, layout.cy, profile.coinCount, layout.scale);
			}
		}

		if (profile.hasWaxSeal && config.enableWaxSeal() && elapsed >= profile.stampMs && !press.stampDone)
		{
			press.stampDone = true;
			soundPlayer.playWaxStamp();
			if (!profile.compactWilderness)
			{
				int puffX = (int) (layout.cx + ((pw / 2.0) - 26) * layout.scale);
				int puffY = (int) (layout.cy + ((ph / 2.0) - 28) * layout.scale);
				particles.spawnWaxPuff(puffX, puffY, profile.waxPuffColor);
				if (profile.goldWaxPuff)
				{
					particles.spawnWaxPuff(puffX, puffY, new Color(0xFB, 0xBF, 0x24));
				}
			}
		}

		if (press.allowScreenshot && elapsed >= SCREENSHOT_MS && !press.screenshotDone)
		{
			press.screenshotDone = true;
			Consumer<HeraldEdition> cb = screenshotCallback;
			if (cb != null)
			{
				cb.accept(edition);
			}
		}

		int fwTotal = config.enableFireworks() ? profile.fireworkWaves : 0;
		if (fwTotal > 0 && elapsed > profile.landMs)
		{
			int wave = (int) ((elapsed - profile.landMs) / 540L);
			if (wave > press.lastFireworkWave && wave < fwTotal)
			{
				press.lastFireworkWave = wave;
				int sideSpread = Math.max(70, (int) (pw * layout.scale * 0.52) + 45);
				int lx = Math.max(40, layout.cx - sideSpread - rng.nextInt(70));
				int rx = Math.min(vw - 40, layout.cx + sideSpread + rng.nextInt(70));
				int fy = Math.max(45, layout.cy - 55 + rng.nextInt(110));
				particles.spawnFirework(lx, fy, tier);
				if (profile.dualFireworks)
				{
					DropTier rightTier = edition.getDrops().get(edition.getDrops().size() - 1).getTier();
					particles.spawnFirework(rx, fy + rng.nextInt(50) - 25, rightTier);
				}
			}
		}
	}

	private static void drawScreenEdgeAura(Graphics2D g2, int vw, int vh, Color liveGlow, long now, float alphaFactor)
	{
		float pulse = (float) ((0.12 + 0.05 * Math.sin(now / 180.0)) * alphaFactor);
		if (pulse <= 0.01f)
		{
			return;
		}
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

	private static void setScaledCrispHints(Graphics2D g2, boolean crisp)
	{
		g2.setRenderingHint(
			RenderingHints.KEY_TEXT_ANTIALIASING,
			crisp ? RenderingHints.VALUE_TEXT_ANTIALIAS_ON : RenderingHints.VALUE_TEXT_ANTIALIAS_OFF
		);
		g2.setRenderingHint(
			RenderingHints.KEY_FRACTIONALMETRICS,
			crisp ? RenderingHints.VALUE_FRACTIONALMETRICS_ON : RenderingHints.VALUE_FRACTIONALMETRICS_OFF
		);
		g2.setRenderingHint(
			RenderingHints.KEY_ANTIALIASING,
			crisp ? RenderingHints.VALUE_ANTIALIAS_ON : RenderingHints.VALUE_ANTIALIAS_OFF
		);
		g2.setRenderingHint(
			RenderingHints.KEY_INTERPOLATION,
			crisp ? RenderingHints.VALUE_INTERPOLATION_BILINEAR : RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR
		);
	}

	private EntranceTransform computeEntranceTransform(
		PressVisualProfile profile,
		long elapsed,
		double enterT,
		double easeOut,
		double effectiveScale,
		double finalTilt,
		boolean dismissing
	)
	{
		double animScale = effectiveScale;
		double angle = finalTilt;
		double slideY = 0.0;
		float enterAlpha = 1.0f;

		if (enterT < 1.0)
		{
			if (profile.compactWilderness)
			{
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
			else if (profile.heavySlam)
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
			else if (profile.tier == DropTier.PET_UNTRADEABLE)
			{
				// Pet / Rare: graceful royal letter descent with gentle pendulum sway (no frantic spin)
				slideY = -72.0 * (1.0 - easeOut);
				animScale = (0.86 + 0.14 * easeOut) * effectiveScale;
				angle = finalTilt + Math.sin(enterT * Math.PI * 1.5) * 0.11 * (1.0 - enterT);
				enterAlpha = (float) Math.min(1.0, 0.15 + 0.85 * easeOut);
			}
			else if (profile.tier == DropTier.LEGENDARY)
			{
				// Legendary: classic 2-rotation EXTRA! broadsheet spin
				animScale = (0.10 + 0.90 * easeOut) * effectiveScale;
				angle = (1.0 - easeOut) * Math.PI * 4.0 + finalTilt;
			}
			else if (profile.tier == DropTier.EPIC)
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

		double jx = 0.0;
		double jy = 0.0;
		if (!profile.compactWilderness && !dismissing)
		{
			if (profile.heavySlam && config.spinEntrance()
				&& elapsed >= profile.landMs && elapsed < profile.landMs + 140L)
			{
				double mag = (1.0 - (elapsed - profile.landMs) / 140.0) * 3.5;
				jx += (rng.nextDouble() - 0.5) * mag;
				jy += (rng.nextDouble() - 0.5) * mag;
			}
			if (profile.hasWaxSeal && config.enableWaxSeal()
				&& elapsed >= profile.stampMs && elapsed < profile.stampMs + 160L)
			{
				double mag = (1.0 - (elapsed - profile.stampMs) / 160.0) * profile.stampJolt;
				jx += (rng.nextDouble() - 0.5) * mag;
				jy += (rng.nextDouble() - 0.5) * mag;
			}
		}

		return new EntranceTransform(animScale, angle, slideY, enterAlpha, jx, jy);
	}

	private static void drawPaperChrome(
		Graphics2D g2,
		DropTier tier,
		PressVisualProfile profile,
		SkinColors skin,
		Color liveGlow,
		int ox,
		int oy,
		int pw,
		int ph,
		long elapsed,
		long now
	)
	{
		if (profile.wantedPoster)
		{
			drawWantedPaperChrome(g2, tier, profile, skin, liveGlow, ox, oy, pw, ph, elapsed, now);
			return;
		}

		// Expanding golden press-slam shockwave ring for Mythic / Double!
		if (!profile.compactWilderness && profile.heavySlam && elapsed >= profile.landMs && elapsed < profile.landMs + 340L)
		{
			double rt = (elapsed - profile.landMs) / 340.0;
			int expand = (int) Math.round(rt * 28.0);
			int ringAlpha = (int) Math.round((1.0 - rt) * 140.0);
			g2.setColor(new Color(liveGlow.getRed(), liveGlow.getGreen(), liveGlow.getBlue(), Math.max(0, ringAlpha)));
			g2.setStroke(new BasicStroke((float) (2.5 - rt * 1.5)));
			g2.drawRect(ox - expand, oy - expand, pw + expand * 2, ph + expand * 2);
		}

		// Soft outer glow/shadow behind paper
		g2.setColor(new Color(0, 0, 0, 110));
		g2.fillRect(ox + 9, oy + 9, pw, ph);
		if (profile.outerGlow)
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
		g2.setPaint(new GradientPaint(0, oy, skin.paperTop, 0, oy + ph, skin.paperBottom));
		g2.fillPolygon(sheet);

		// Subtle archival paper grain
		g2.setColor(tier.isDarkEdition() ? new Color(255, 224, 150, 6) : new Color(40, 28, 14, 4));
		for (int gy = oy + 6; gy < oy + ph - 6; gy += 6)
		{
			g2.fillRect(ox + 4, gy, pw - 8, 1);
		}

		// Double crisp pixel border (gilded inner rule on dark collector editions)
		g2.setColor(skin.borderOuter);
		g2.setStroke(new BasicStroke(2f));
		g2.drawRect(ox + 2, oy + 2, pw - 4, ph - 6);
		g2.setColor(skin.borderInner);
		g2.setStroke(new BasicStroke(1f));
		g2.drawRect(ox + 6, oy + 6, pw - 12, ph - 14);

		// Diagonal metallic foil shimmer sweep for Legendary / Mythic / Pet / Double
		if (profile.shimmer)
		{
			drawShimmerSweep(g2, tier.isDarkEdition(), ox, oy, pw, ph, now);
		}
	}

	private static void drawWantedPaperChrome(
		Graphics2D g2,
		DropTier tier,
		PressVisualProfile profile,
		SkinColors skin,
		Color liveGlow,
		int ox,
		int oy,
		int pw,
		int ph,
		long elapsed,
		long now
	)
	{
		if (!profile.compactWilderness && profile.heavySlam && elapsed >= profile.landMs && elapsed < profile.landMs + 340L)
		{
			double rt = (elapsed - profile.landMs) / 340.0;
			int expand = (int) Math.round(rt * 26.0);
			int ringAlpha = (int) Math.round((1.0 - rt) * 145.0);
			g2.setColor(new Color(liveGlow.getRed(), liveGlow.getGreen(), liveGlow.getBlue(), Math.max(0, ringAlpha)));
			g2.setStroke(new BasicStroke((float) (2.5 - rt * 1.5)));
			g2.drawRect(ox - expand, oy - expand, pw + expand * 2, ph + expand * 2);
		}

		// Grounded dark poster drop shadow (single rugged sheet bolted to a Wilderness bounty board)
		g2.setColor(new Color(0, 0, 0, 140));
		g2.fillRect(ox + 7, oy + 7, pw - 1, ph - 1);
		if (profile.outerGlow)
		{
			g2.setColor(new Color(liveGlow.getRed(), liveGlow.getGreen(), liveGlow.getBlue(), 66));
			g2.fillRect(ox - 4, oy - 4, pw + 8, ph + 6);
		}

		// Dramatic weathered/torn horizontal bounty poster silhouette (visible ragged chunks along all 4 edges)
		Polygon poster = new Polygon();
		poster.addPoint(ox + 3, oy);
		poster.addPoint(ox + 62, oy);
		poster.addPoint(ox + 68, oy + 4);
		poster.addPoint(ox + 76, oy);
		poster.addPoint(ox + pw / 2 - 20, oy);
		poster.addPoint(ox + pw / 2 - 14, oy + 3);
		poster.addPoint(ox + pw / 2 - 7, oy);
		poster.addPoint(ox + pw - 96, oy);
		poster.addPoint(ox + pw - 89, oy + 5);
		poster.addPoint(ox + pw - 80, oy);
		poster.addPoint(ox + pw - 4, oy);
		poster.addPoint(ox + pw, oy + 5);
		poster.addPoint(ox + pw, oy + 62);
		poster.addPoint(ox + pw - 5, oy + 70);
		poster.addPoint(ox + pw, oy + 78);
		poster.addPoint(ox + pw, oy + ph - 52);
		poster.addPoint(ox + pw - 4, oy + ph - 44);
		poster.addPoint(ox + pw, oy + ph - 36);
		poster.addPoint(ox + pw, oy + ph - 6);
		poster.addPoint(ox + pw - 6, oy + ph);
		for (int bx = ox + pw - 18; bx >= ox + 18; bx -= 24)
		{
			int idx = Math.abs(bx) / 24;
			int jag = (idx % 4 == 1) ? 5 : ((idx % 3 == 0) ? 2 : 0);
			poster.addPoint(bx, oy + ph - jag);
		}
		poster.addPoint(ox + 5, oy + ph);
		poster.addPoint(ox, oy + ph - 5);
		poster.addPoint(ox, oy + ph - 68);
		poster.addPoint(ox + 5, oy + ph - 60);
		poster.addPoint(ox, oy + ph - 52);
		poster.addPoint(ox, oy + 58);
		poster.addPoint(ox + 4, oy + 50);
		poster.addPoint(ox, oy + 42);
		poster.addPoint(ox, oy + 4);

		g2.setPaint(new GradientPaint(0, oy, skin.paperTop, 0, oy + ph, skin.paperBottom));
		g2.fillPolygon(poster);

		Shape prevClip = g2.getClip();
		g2.clip(poster);

		// Deep fire-singed radial corner scorch stains (authentic burnt Wilderness bounty poster edges!)
		Color charCol = tier.isDarkEdition() ? new Color(150, 32, 12, 54) : new Color(34, 13, 4, 96);
		Color charZero = new Color(charCol.getRed(), charCol.getGreen(), charCol.getBlue(), 0);
		drawCornerScorch(g2, ox, oy, 68f, charCol, charZero);
		drawCornerScorch(g2, ox + pw, oy, 68f, charCol, charZero);
		drawCornerScorch(g2, ox, oy + ph, 68f, charCol, charZero);
		drawCornerScorch(g2, ox + pw, oy + ph, 68f, charCol, charZero);

		// Perimeter burnt rim shading
		Color scorchEdge = tier.isDarkEdition() ? new Color(165, 42, 14, 34) : new Color(38, 14, 4, 62);
		g2.setColor(scorchEdge);
		g2.fillRect(ox, oy, pw, 6);
		g2.fillRect(ox, oy + ph - 7, pw, 7);
		g2.fillRect(ox, oy, 6, ph);
		g2.fillRect(ox + pw - 6, oy, 6, ph);

		// Coarse weathered parchment & woodblock horizontal grain
		g2.setColor(tier.isDarkEdition() ? new Color(255, 214, 150, 8) : new Color(48, 22, 8, 10));
		for (int gy = oy + 8; gy < oy + ph - 8; gy += 4)
		{
			g2.fillRect(ox + 6, gy, pw - 12, 1);
		}

		// Heavy charred outer frame & burnt inner poster rule
		g2.setColor(skin.borderOuter);
		g2.setStroke(new BasicStroke(2.5f));
		g2.drawRect(ox + 2, oy + 2, pw - 4, ph - 5);
		g2.setColor(skin.borderInner);
		g2.setStroke(new BasicStroke(1.2f));
		g2.drawRect(ox + 6, oy + 6, pw - 12, ph - 13);

		// Heavy riveted iron L-corner plates (bolted to the Ferox / Wilderness bounty post!)
		drawIronCornerBracket(g2, ox + 4, oy + 4, 1, 1);
		drawIronCornerBracket(g2, ox + pw - 5, oy + 4, -1, 1);
		drawIronCornerBracket(g2, ox + 4, oy + ph - 6, 1, -1);
		drawIronCornerBracket(g2, ox + pw - 5, oy + ph - 6, -1, -1);

		if (profile.shimmer)
		{
			drawShimmerSweep(g2, tier.isDarkEdition(), ox, oy, pw, ph, now);
		}
		g2.setClip(prevClip);
	}

	private static void drawCornerScorch(Graphics2D g2, int cx, int cy, float radius, Color inner, Color outer)
	{
		int r = (int) Math.ceil(radius);
		RadialGradientPaint paint = new RadialGradientPaint(
			new Point2D.Float(cx, cy),
			radius,
			new float[]{0f, 0.55f, 1f},
			new Color[]{
				inner,
				new Color(inner.getRed(), inner.getGreen(), inner.getBlue(), inner.getAlpha() / 3),
				outer
			}
		);
		g2.setPaint(paint);
		g2.fillRect(cx - r, cy - r, r * 2, r * 2);
	}

	private static void drawIronCornerBracket(Graphics2D g2, int cx, int cy, int dx, int dy)
	{
		// 12x12 riveted dark-iron L-bracket plate with metallic rivet highlight
		int arm = 12;
		int thick = 5;
		int hx = dx > 0 ? cx : cx - arm;
		int hy = dy > 0 ? cy : cy - thick;
		int vx = dx > 0 ? cx : cx - thick;
		int vy = dy > 0 ? cy : cy - arm;

		g2.setColor(new Color(0, 0, 0, 120));
		g2.fillRect(hx + 1, hy + 1, arm, thick);
		g2.fillRect(vx + 1, vy + 1, thick, arm);

		g2.setColor(new Color(0x23, 0x1B, 0x17));
		g2.fillRect(hx, hy, arm, thick);
		g2.fillRect(vx, vy, thick, arm);

		g2.setColor(new Color(0x4A, 0x3D, 0x35));
		g2.fillRect(hx + 1, hy + 1, arm - 2, thick - 2);
		g2.fillRect(vx + 1, vy + 1, thick - 2, arm - 2);

		// Metallic rivet stud in the corner elbow
		int rx = dx > 0 ? cx + 2 : cx - 4;
		int ry = dy > 0 ? cy + 2 : cy - 4;
		g2.setColor(new Color(0x16, 0x11, 0x0E));
		g2.fillRect(rx, ry, 3, 3);
		g2.setColor(new Color(0xDF, 0xD6, 0xCA));
		g2.fillRect(rx, ry, 1, 1);
	}

	private static void drawShimmerSweep(Graphics2D g2, boolean darkEdition, int ox, int oy, int pw, int ph, long now)
	{
		Shape prevClip = g2.getClip();
		g2.clipRect(ox + 4, oy + 4, pw - 8, ph - 10);
		int sweepX = ox + (int) ((now * 0.28) % (pw + 220)) - 110;
		Color midShine = darkEdition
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

	private int drawMastheadAndHeadline(
		Graphics2D g2,
		HeraldEdition edition,
		DropTier tier,
		PressVisualProfile profile,
		SkinColors skin,
		Color liveGlow,
		int ox,
		int oy,
		int pw,
		Font fMasthead,
		Font fHeadline,
		Font fSmall
	)
	{
		if (profile.wantedPoster)
		{
			return drawWantedHeader(g2, edition, tier, profile, skin, liveGlow, ox, oy, pw, fMasthead, fHeadline, fSmall);
		}

		int yCur = oy + 10;

		if (profile.bannerText != null)
		{
			g2.setColor(profile.bannerColor);
			g2.fillRect(ox + 8, yCur, pw - 16, 15);
			g2.setColor(new Color(0xFE, 0xF0, 0x8A));
			g2.setFont(fSmall);
			drawCenteredString(g2, profile.bannerText, 0, yCur + 11);
			yCur += 17;
		}

		// Masthead: THE VARROCK HERALD
		g2.setFont(fMasthead);
		g2.setColor(skin.mastheadTitleCol);
		String mastheadTitle = "THE VARROCK HERALD";
		int mastW = g2.getFontMetrics().stringWidth(mastheadTitle);
		drawCenteredString(g2, mastheadTitle, 0, yCur + 19);

		g2.setFont(fSmall);
		g2.setColor(skin.inkMuted);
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
		g2.setColor(skin.mastheadRuleCol);
		g2.fillRect(ox + 10, ruleY, pw - 20, 2);
		g2.fillRect(ox + 10, ruleY + 3, pw - 20, 1);

		// Screaming full-width headline featuring the player!
		int headY = ruleY + 18;
		g2.setFont(fHeadline);
		g2.setColor(skin.headlineCol);
		drawCenteredString(g2, ellipsize(g2, edition.getHeadline(), pw - 26), 0, headY);

		g2.setColor(skin.dividerCol);
		g2.fillRect(ox + 10, headY + 6, pw - 20, 1);

		return headY + 10;
	}

	private int drawWantedHeader(
		Graphics2D g2,
		HeraldEdition edition,
		DropTier tier,
		PressVisualProfile profile,
		SkinColors skin,
		Color liveGlow,
		int ox,
		int oy,
		int pw,
		Font fMasthead,
		Font fHeadline,
		Font fSmall
	)
	{
		// Stark dark-crimson/charred WANTED header slab (completely distinct from newspaper masthead!)
		int slabX = ox + 17;
		int slabY = oy + 10;
		int slabW = pw - 34;
		int slabH = 29;

		Color slabTop;
		Color slabBot;
		Color slabTrim;
		if (tier == DropTier.MYTHIC || profile.isDouble)
		{
			slabTop = new Color(0x6D, 0x0F, 0x1C);
			slabBot = new Color(0x3B, 0x08, 0x10);
			slabTrim = liveGlow;
		}
		else if (tier == DropTier.PET_UNTRADEABLE)
		{
			slabTop = new Color(0x06, 0x4E, 0x3B);
			slabBot = new Color(0x04, 0x2F, 0x24);
			slabTrim = new Color(0xEA, 0xB3, 0x08);
		}
		else
		{
			slabTop = new Color(0x52, 0x12, 0x12);
			slabBot = new Color(0x2D, 0x09, 0x09);
			slabTrim = new Color(0xC2, 0x7A, 0x38);
		}

		g2.setPaint(new GradientPaint(0, slabY, slabTop, 0, slabY + slabH, slabBot));
		g2.fillRect(slabX, slabY, slabW, slabH);
		g2.setColor(slabTrim);
		g2.setStroke(new BasicStroke(1.2f));
		g2.drawRect(slabX, slabY, slabW, slabH);

		// Bold wide-spaced WANTED title flanked by hand-crafted OSRS pixel Wilderness PK skulls
		String titleText = profile.isDouble ? "2X WANTED" : "W A N T E D";
		g2.setFont(fMasthead);
		int titleW = g2.getFontMetrics().stringWidth(titleText);
		g2.setColor(new Color(0, 0, 0, 145));
		drawCenteredString(g2, titleText, 1, slabY + 23);
		g2.setColor(tier == DropTier.PET_UNTRADEABLE ? new Color(0x6E, 0xE7, 0xB7) : new Color(0xFE, 0xF0, 0x8A));
		drawCenteredString(g2, titleText, 0, slabY + 22);

		int skullOffset = titleW / 2 + 16;
		int skullCy = slabY + 14;
		Color skullBone = tier == DropTier.PET_UNTRADEABLE
			? new Color(0xA7, 0xF3, 0xD0)
			: (tier == DropTier.MYTHIC || profile.isDouble ? liveGlow : new Color(0xF6, 0xEB, 0xD4));
		Color skullOutline = new Color(0x18, 0x08, 0x06);
		drawPixelWildySkull(g2, -skullOffset, skullCy, skullBone, skullOutline);
		drawPixelWildySkull(g2, skullOffset, skullCy, skullBone, skullOutline);

		// Left & Right metadata inside the dark WANTED slab (Wildy Level + Dead or Alive | Issue + Date)
		g2.setFont(fSmall);
		int earMaxW = Math.max(52, (slabW - (titleW + 52)) / 2 - 8);
		String wildyLoc = edition.getWildernessLevel() > 0
			? "LVL " + edition.getWildernessLevel() + " WILDY"
			: "WILDERNESS";
		g2.setColor(new Color(0xFC, 0xD3, 0x4D));
		g2.drawString(ellipsize(g2, wildyLoc, earMaxW), slabX + 7, slabY + 12);
		g2.setColor(new Color(0xE7, 0xD5, 0xB8));
		g2.drawString(ellipsize(g2, "DEAD OR ALIVE", earMaxW), slabX + 7, slabY + 23);

		String dateStamp = formatMastheadDate(edition.getTimestamp(), config.mastheadDateFormat());
		if (dateStamp != null)
		{
			g2.setColor(new Color(0xFC, 0xD3, 0x4D));
			drawRightString(g2, ellipsize(g2, "#" + edition.getIssueNumber(), earMaxW), slabX + slabW - 7, slabY + 12);
			g2.setColor(new Color(0xE7, 0xD5, 0xB8));
			drawRightString(g2, ellipsize(g2, dateStamp, earMaxW), slabX + slabW - 7, slabY + 23);
		}
		else
		{
			g2.setColor(new Color(0xFC, 0xD3, 0x4D));
			drawRightString(g2, ellipsize(g2, "BOUNTY #" + edition.getIssueNumber(), earMaxW), slabX + slabW - 7, slabY + 18);
		}

		// Bold Bounty Reward & Headline ribbon directly under the dark WANTED slab
		int headY = slabY + slabH + 17;
		g2.setFont(fHeadline);
		g2.setColor(skin.headlineCol);
		drawCenteredString(g2, ellipsize(g2, edition.getHeadline(), pw - 28), 0, headY);

		// Heavy charred double divider below headline
		g2.setColor(skin.mastheadRuleCol);
		g2.fillRect(ox + 12, headY + 5, pw - 24, 2);

		return headY + 10;
	}

	private static void drawPixelWildySkull(Graphics2D g2, int cx, int cy, Color bone, Color outline)
	{
		// Crisp 13x14 OSRS-style Wilderness PK skull
		int x = cx - 6;
		int y = cy - 7;
		g2.setColor(outline);
		g2.fillRect(x + 2, y, 9, 1);
		g2.fillRect(x + 1, y + 1, 11, 2);
		g2.fillRect(x, y + 3, 13, 6);
		g2.fillRect(x + 1, y + 9, 11, 2);
		g2.fillRect(x + 2, y + 11, 9, 3);

		g2.setColor(bone);
		g2.fillRect(x + 2, y + 1, 9, 2);
		g2.fillRect(x + 1, y + 3, 11, 5);
		g2.fillRect(x + 2, y + 8, 9, 2);
		g2.fillRect(x + 3, y + 10, 7, 3);

		// Eye sockets, nose cavity, and jaw teeth
		g2.setColor(outline);
		g2.fillRect(x + 3, y + 4, 2, 3);
		g2.fillRect(x + 8, y + 4, 2, 3);
		g2.fillRect(x + 6, y + 7, 1, 2);
		g2.fillRect(x + 4, y + 11, 1, 2);
		g2.fillRect(x + 6, y + 11, 1, 2);
		g2.fillRect(x + 8, y + 11, 1, 2);
	}

	private void drawSealOrStamp(
		Graphics2D g2,
		PressVisualProfile profile,
		Color liveGlow,
		int ox,
		int oy,
		int pw,
		int ph,
		long elapsed,
		Font fSmall
	)
	{
		if (!profile.hasWaxSeal)
		{
			if (profile.wantedPoster)
			{
				drawWantedInkStamp(g2, ox + pw - 44, oy + ph - 30, fSmall);
			}
			else
			{
				drawRareInkStamp(g2, ox + pw - 42, oy + ph - 27, fSmall);
			}
		}
		else if (config.enableWaxSeal() && elapsed >= profile.stampMs)
		{
			double st = Math.min(1.0, (elapsed - profile.stampMs) / 140.0);
			double sScale = 2.3 - 1.3 * (1.0 - Math.pow(1.0 - st, 3.0));
			if (profile.wantedPoster)
			{
				drawWantedBountyStamp(g2, profile, liveGlow, ox + pw - 39, oy + ph - 38, sScale, fSmall);
			}
			else if (profile.sealImage != null)
			{
				AffineTransform beforeSeal = g2.getTransform();
				g2.translate(ox + pw - 26, oy + ph - 28);
				g2.rotate(0.14);
				g2.scale(sScale, sScale);
				g2.drawImage(profile.sealImage, -26, -26, 52, 52, null);
				g2.setTransform(beforeSeal);
			}
		}
	}

	/**
	 * Bespoke animated circular Wilderness Skull-Crest Bounty Stamp (replaces the Varrock wax seal on Wanted Posters).
	 */
	private static void drawWantedBountyStamp(
		Graphics2D g2,
		PressVisualProfile profile,
		Color liveGlow,
		int sx,
		int sy,
		double scale,
		Font fSmall
	)
	{
		DropTier tier = profile.tier;
		Color ringCol;
		Color discFill;
		Color ribbonFill;
		Color textCol;
		Color skullBone;
		Color skullOutline;
		String bannerLabel;

		if (profile.isDouble)
		{
			ringCol = new Color(0xF5, 0x9E, 0x0B);
			discFill = new Color(0x45, 0x0A, 0x0A, 218);
			ribbonFill = new Color(0x99, 0x1B, 0x1B);
			textCol = new Color(0xFE, 0xF0, 0x8A);
			skullBone = liveGlow;
			skullOutline = new Color(0x1C, 0x07, 0x06);
			bannerLabel = "2X BOUNTY";
		}
		else if (tier == DropTier.MYTHIC)
		{
			ringCol = liveGlow;
			discFill = new Color(0x3B, 0x0A, 0x0A, 224);
			ribbonFill = new Color(0x88, 0x13, 0x37);
			textCol = new Color(0xFE, 0xF0, 0x8A);
			skullBone = liveGlow;
			skullOutline = new Color(0x1C, 0x07, 0x06);
			bannerLabel = "MYTHIC!";
		}
		else if (tier == DropTier.PET_UNTRADEABLE)
		{
			ringCol = new Color(0x10, 0xB9, 0x81);
			discFill = new Color(0x06, 0x2B, 0x1E, 224);
			ribbonFill = new Color(0x06, 0x5F, 0x46);
			textCol = new Color(0xD1, 0xFA, 0xE5);
			skullBone = new Color(0x6E, 0xE7, 0xB7);
			skullOutline = new Color(0x04, 0x18, 0x11);
			bannerLabel = "RELIC!";
		}
		else
		{
			// Epic & Legendary: distressed blood-crimson bounty ink stamp with crisp ivory skull
			ringCol = new Color(0x99, 0x1B, 0x1B);
			discFill = new Color(0xEC, 0xD2, 0xA8, 224);
			ribbonFill = new Color(0x8B, 0x11, 0x11);
			textCol = new Color(0xFE, 0xF0, 0x8A);
			skullBone = new Color(0xFD, 0xF3, 0xDE);
			skullOutline = new Color(0x6B, 0x0F, 0x0F);
			bannerLabel = tier == DropTier.LEGENDARY ? "CLAIMED!" : "BOUNTY!";
		}

		AffineTransform before = g2.getTransform();
		g2.translate(sx, sy);
		g2.rotate(-0.22);
		g2.scale(scale, scale);

		int rOuter = 28;
		int rInner = 23;

		// Subtle stamp shadow + translucent stamp disc
		g2.setColor(new Color(0, 0, 0, 88));
		g2.fillOval(-rOuter + 2, -rOuter + 2, rOuter * 2, rOuter * 2);
		g2.setColor(discFill);
		g2.fillOval(-rOuter, -rOuter, rOuter * 2, rOuter * 2);

		// Heavy double bounty seal rings
		g2.setColor(ringCol);
		g2.setStroke(new BasicStroke(2.4f));
		g2.drawOval(-rOuter, -rOuter, rOuter * 2, rOuter * 2);
		g2.setStroke(new BasicStroke(1.0f));
		g2.drawOval(-rInner, -rInner, rInner * 2, rInner * 2);

		// 8 rugged notch ticks between outer and inner ring (stamped sheriff/bounty crest feel)
		for (int i = 0; i < 8; i++)
		{
			double a = i * (Math.PI / 4.0);
			int x1 = (int) Math.round(Math.cos(a) * (rInner + 1));
			int y1 = (int) Math.round(Math.sin(a) * (rInner + 1));
			int x2 = (int) Math.round(Math.cos(a) * (rOuter - 1));
			int y2 = (int) Math.round(Math.sin(a) * (rOuter - 1));
			g2.drawLine(x1, y1, x2, y2);
		}

		// Centered crisp pixel OSRS Wilderness PK skull in upper half of seal
		drawPixelWildySkull(g2, 0, -12, skullBone, skullOutline);

		// Compact horizontal stamp banner ribbon cutting cleanly across the middle
		int ribW = 60;
		int ribY = -3;
		int ribH = 12;
		g2.setColor(new Color(0, 0, 0, 95));
		g2.fillRect(-ribW / 2 + 1, ribY + 1, ribW, ribH);
		g2.setColor(ribbonFill);
		g2.fillRect(-ribW / 2, ribY, ribW, ribH);
		g2.setColor(ringCol);
		g2.setStroke(new BasicStroke(1.2f));
		g2.drawRect(-ribW / 2, ribY, ribW, ribH);

		g2.setFont(fSmall);
		g2.setColor(textCol);
		drawCenteredString(g2, bannerLabel, 0, 7);

		// Lower stamp label cleanly centered inside the bottom arc with zero overlap
		g2.setColor(ringCol);
		drawCenteredString(g2, "WILDY", 0, 18);

		g2.setTransform(before);
	}

	private static void drawCornerBadge(
		Graphics2D g2,
		int x,
		int y,
		int width,
		double rotation,
		Color fill,
		String text,
		double badgeScale,
		Font fSmall
	)
	{
		int halfW = width / 2;
		AffineTransform beforeTag = g2.getTransform();
		g2.translate(x, y);
		g2.rotate(rotation);
		g2.scale(badgeScale, badgeScale);
		g2.setColor(new Color(0, 0, 0, 105));
		g2.fillRect(-halfW + 2, -6, width, 16);
		g2.setColor(fill);
		g2.fillRect(-halfW, -8, width, 16);
		g2.setColor(new Color(0xFD, 0xE0, 0x47));
		g2.setStroke(new BasicStroke(1.5f));
		g2.drawRect(-halfW, -8, width, 16);
		g2.setFont(fSmall);
		drawCenteredString(g2, text, 0, 4);
		g2.setTransform(beforeTag);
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
		SkinColors skin,
		boolean wantedPoster,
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

		// Subtle vertical column rule
		g2.setColor(skin.dividerCol);
		g2.fillRect(dividerX, bodyY + 2, 1, bodyH - 4);

		// LEFT: Large 3D character cutout + Player Name (mugshot corner ticks on Wanted Poster)
		drawUnboxedProtagonist(g2, leftColX, bodyY, leftColW, bodyH, edition, tier, skin, wantedPoster, now, fBold);

		// RIGHT TOP: Editorial Drop Callout (Unboxed Glowing Item Sprite + Full Untruncated Name + Value + Source/KC)
		int itemRowY = bodyY + 2;
		int iconSize = 48;
		drawUnboxedLootIcon(g2, rightX, itemRowY, iconSize, 44, drop, tier.isDarkEdition(), now);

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
		g2.setColor(skin.inkMain);
		g2.drawString(ellipsize(g2, fullItemName, infoW), infoX, itemRowY + 13);

		// Line 2: Value + Drop Rate (ellipsized safely so long untradeable labels never overflow right border)
		g2.setFont(fBold);
		String rawValStr = HeraldEdition.formatDropValue(drop);
		String valStr = (wantedPoster && !drop.isPet() && !drop.isUntradeable() && drop.getTotalValue() > 0L)
			? "BOUNTY: " + rawValStr
			: rawValStr;
		if (g2.getFontMetrics().stringWidth(valStr) > infoW)
		{
			valStr = rawValStr;
		}
		g2.setColor(skin.valueCol);
		g2.drawString(ellipsize(g2, valStr, infoW), infoX, itemRowY + 27);
		if (drop.getDropRate() != null && !drop.getDropRate().isBlank())
		{
			int valW = g2.getFontMetrics().stringWidth(valStr);
			int remW = infoW - valW - 2;
			if (remW > 30)
			{
				g2.setFont(fSmall);
				g2.setColor(skin.inkMuted);
				String rateText = " • Rate: " + drop.getDropRate();
				if (g2.getFontMetrics().stringWidth(rateText) > remW)
				{
					rateText = " • " + drop.getDropRate();
				}
				g2.drawString(ellipsize(g2, rateText, remW), infoX + valW + 2, itemRowY + 27);
			}
		}

		// Line 3: Source + Full KC (prefixed TARGET: on Wanted Poster for bounty dossier feel!)
		g2.setFont(fSmall);
		g2.setColor(skin.inkMuted);
		String srcPrefix = wantedPoster ? "TARGET: " : "";
		String srcKc = srcPrefix + edition.getSourceName()
			+ (edition.getKillCount() > 0 ? String.format(Locale.US, " • KC %,d", edition.getKillCount()) : "");
		g2.drawString(ellipsize(g2, srcKc, infoW), infoX, itemRowY + 41);

		if (wantedPoster)
		{
			// Recessed Bounty Dossier intel box with crimson/gold left accent bar (distinct from flat newspaper copy!)
			int boxY = itemRowY + 49;
			int boxH = Math.max(36, (bodyY + bodyH - 18) - boxY);
			int boxW = rightW - 24;
			g2.setColor(tier.isDarkEdition() ? new Color(255, 224, 175, 16) : new Color(46, 20, 7, 30));
			g2.fillRect(rightX, boxY, boxW, boxH);
			g2.setColor(skin.headlineCol);
			g2.fillRect(rightX, boxY, 3, boxH);
			g2.setFont(fRegular);
			g2.setColor(skin.inkMain);
			drawWrappedText(g2, edition.getLeadCopy(), rightX + 8, boxY + 14, boxW - 14, 15, 3);
		}
		else
		{
			// Thin horizontal newspaper sub-rule separating item header from article copy
			int ruleY = itemRowY + 47;
			g2.setColor(skin.dividerCol);
			g2.fillRect(rightX, ruleY, rightW - 2, 1);

			// RIGHT BOTTOM: Curated OSRS Reporter Copy + Rotating NPC Quote (leaves clean corner for wax seal!)
			g2.setFont(fRegular);
			g2.setColor(skin.inkMain);
			drawWrappedText(g2, edition.getLeadCopy(), rightX, ruleY + 16, rightW - 36, 15, 3);
		}

		g2.setFont(fSmall);
		g2.setColor(skin.inkMuted);
		String quote = (edition.getNpcQuote() != null && !edition.getNpcQuote().isBlank())
			? edition.getNpcQuote()
			: "\"Read all about it!\" - Benny";
		g2.drawString(ellipsize(g2, quote, rightW - 64), rightX, bodyY + bodyH - 4);
	}

	private void renderDoubleBody(
		Graphics2D g2,
		HeraldEdition edition,
		DropTier tier,
		SkinColors skin,
		boolean wantedPoster,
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

		g2.setColor(skin.dividerCol);
		g2.fillRect(dividerX, bodyY + 2, 1, bodyH - 4);

		drawUnboxedProtagonist(g2, leftColX, bodyY, leftColW, bodyH, edition, tier, skin, wantedPoster, now, fBold);

		HeraldEdition.FeaturedDrop first = edition.getDrops().get(0);
		HeraldEdition.FeaturedDrop second = edition.getDrops().get(1);

		// Twin stacked loot rows on the right — balanced vertical spacing, full item names!
		drawDoubleLootRow(g2, rightX, bodyY + 8, rightW, first, tier, skin, wantedPoster, now, fBold, fRegular, fSmall);
		g2.setColor(skin.dividerCol);
		g2.fillRect(rightX, bodyY + 55, rightW - 2, 1);
		drawDoubleLootRow(g2, rightX, bodyY + 61, rightW, second, tier, skin, wantedPoster, now, fBold, fRegular, fSmall);

		// Compact source + formatted KC footer in the right column
		g2.setFont(fSmall);
		g2.setColor(skin.inkMuted);
		String srcLine = edition.getSourceName()
			+ (edition.getKillCount() > 0 ? String.format(Locale.US, " • KC %,d", edition.getKillCount()) : "")
			+ (wantedPoster ? " — \"Bank that now!\"" : " — \"Double spoon!\"");
		g2.drawString(ellipsize(g2, srcLine, rightW - 50), rightX, bodyY + bodyH - 4);
	}

	private void drawDoubleLootRow(
		Graphics2D g2,
		int x,
		int y,
		int w,
		HeraldEdition.FeaturedDrop drop,
		DropTier paperTier,
		SkinColors skin,
		boolean wantedPoster,
		long now,
		Font fBold,
		Font fRegular,
		Font fSmall
	)
	{
		drawUnboxedLootIcon(g2, x, y, 42, 40, drop, paperTier.isDarkEdition(), now);
		int tx = x + 48;
		int tw = w - 50;
		String name = (drop.getQuantity() > 1 ? drop.getQuantity() + "x " : "") + drop.getItemName();

		Font itemFont = fBold.deriveFont(Font.BOLD, 14f);
		g2.setFont(itemFont);
		if (g2.getFontMetrics().stringWidth(name) > tw)
		{
			g2.setFont(fRegular);
		}
		g2.setColor(skin.inkMain);
		g2.drawString(ellipsize(g2, name, tw), tx, y + 16);

		g2.setFont(fSmall);
		Color rowValCol = paperTier.isDarkEdition()
			? drop.getTier().getGlow()
			: (wantedPoster ? SkinColors.wantedLightValueColor(drop.getTier()) : drop.getTier().getAccent());
		g2.setColor(rowValCol);
		String valLine = HeraldEdition.formatDropValue(drop)
			+ (drop.getDropRate() != null && !drop.getDropRate().isBlank() ? " • " + drop.getDropRate() : "");
		g2.drawString(ellipsize(g2, valLine, tw), tx, y + 32);
	}

	private void drawUnboxedLootIcon(
		Graphics2D g2,
		int x,
		int y,
		int w,
		int h,
		HeraldEdition.FeaturedDrop drop,
		boolean darkPaper,
		long now
	)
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
			int shAlpha = darkPaper ? (int) Math.round(68 + 24 * bobNorm) : (int) Math.round(32 + 16 * bobNorm);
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
		SkinColors skin,
		boolean wantedPoster,
		long now,
		Font fBold
	)
	{
		int cx = x + w / 2;
		int captionH = 24;
		int artH = h - captionH;
		int artCenterY = y + artH / 2 - 2;

		if (wantedPoster)
		{
			// Recessed dark sepia-charcoal Wanted Mugshot frame with height-chart hash ticks & riveted nameplate!
			int frameX = x + 4;
			int frameY = y + 1;
			int frameW = w - 8;
			int frameH = h - 3;
			int plaqueH = 20;
			int photoH = frameH - plaqueH;

			Color bgTop = tier == DropTier.PET_UNTRADEABLE
				? new Color(0x0B, 0x1D, 0x15)
				: (tier == DropTier.MYTHIC ? new Color(0x1D, 0x0C, 0x09) : new Color(0x32, 0x1D, 0x11));
			Color bgBot = tier == DropTier.PET_UNTRADEABLE
				? new Color(0x06, 0x10, 0x0C)
				: (tier == DropTier.MYTHIC ? new Color(0x0E, 0x06, 0x05) : new Color(0x1C, 0x10, 0x09));
			g2.setPaint(new GradientPaint(0, frameY, bgTop, 0, frameY + photoH, bgBot));
			g2.fillRect(frameX, frameY, frameW, photoH);

			// Subtle mugshot height-chart horizontal rule ticks behind character
			g2.setColor(new Color(245, 222, 179, 18));
			for (int ly = frameY + 12; ly < frameY + photoH - 6; ly += 13)
			{
				g2.fillRect(frameX + 4, ly, frameW - 8, 1);
				g2.fillRect(frameX + 4, ly - 2, 4, 1);
				g2.fillRect(frameX + frameW - 8, ly - 2, 4, 1);
			}

			// Warm crimson/emerald mugshot spotlight behind character
			Color glow = tier == DropTier.PET_UNTRADEABLE ? tier.getGlow() : new Color(0xDC, 0x26, 0x26);
			float auraR = Math.min(frameW, photoH) * 0.56f;
			int auraSpan = (int) Math.ceil(auraR * 2.0f) + 2;
			RadialGradientPaint aura = new RadialGradientPaint(
				new Point2D.Float(cx, frameY + photoH / 2f),
				auraR,
				new float[]{0f, 0.45f, 1f},
				new Color[]{
					new Color(glow.getRed(), glow.getGreen(), glow.getBlue(), 72),
					new Color(glow.getRed(), glow.getGreen(), glow.getBlue(), 26),
					new Color(glow.getRed(), glow.getGreen(), glow.getBlue(), 0)
				}
			);
			Shape prevClip = g2.getClip();
			g2.clipRect(frameX + 1, frameY + 1, frameW - 2, photoH - 2);
			g2.setPaint(aura);
			g2.fillRect(cx - auraSpan / 2, frameY + photoH / 2 - auraSpan / 2, auraSpan, auraSpan);
			g2.setClip(prevClip);

			// Outer mugshot woodcut frame + dark charred nameplate plaque at bottom
			g2.setColor(new Color(0x1D, 0x0E, 0x07));
			g2.fillRect(frameX, frameY + photoH, frameW, plaqueH);
			g2.setColor(skin.borderOuter);
			g2.setStroke(new BasicStroke(1.6f));
			g2.drawRect(frameX, frameY, frameW, frameH);
			g2.setColor(skin.borderInner);
			g2.setStroke(new BasicStroke(1f));
			g2.drawLine(frameX + 1, frameY + photoH, frameX + frameW - 1, frameY + photoH);
		}
		else
		{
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
		}

		BufferedImage livePortrait = edition.getPortraitSnapshot();
		if (livePortrait != null)
		{
			// Crisp BILINEAR downscale of high-res 240x280 outlined portrait (sharp, zero bicubic blur!)
			Object prevInterp = g2.getRenderingHint(RenderingHints.KEY_INTERPOLATION);
			g2.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);

			int drawH = artH + 14;
			int drawW = (int) Math.round(drawH * ((double) livePortrait.getWidth() / Math.max(1, livePortrait.getHeight())));
			int drawX = cx - drawW / 2 + edition.getPortraitOffsetX();
			// Lift portrait cleanly above caption / mugshot nameplate
			int drawY = (y + artH - 3) - drawH + edition.getPortraitOffsetY();
			Shape prevClip = g2.getClip();
			if (wantedPoster)
			{
				g2.clipRect(x + 6, y + 2, w - 12, h - 25);
			}
			else
			{
				g2.clipRect(x - 2, y - 4, w + 4, artH + 4);
			}
			g2.drawImage(livePortrait, drawX, drawY, drawW, drawH, null);
			g2.setClip(prevClip);

			g2.setRenderingHint(
				RenderingHints.KEY_INTERPOLATION,
				prevInterp != null ? prevInterp : RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR
			);
		}
		else
		{
			// Classic pixel adventurer bust fallback
			drawFallbackPixelHero(g2, cx, artCenterY + 6, edition.getAccountType());
		}

		// Bottom Player Name (+ native OSRS Ironman icon ONLY for Ironman accounts!)
		int nameY = wantedPoster ? (y + h - 7) : (y + h - 4);
		Color nameCol = wantedPoster ? new Color(0xFE, 0xF0, 0x8A) : skin.inkMain;
		g2.setFont(fBold);
		String pName = ellipsize(g2, edition.getPlayerName(), w - 20);
		int nameW = g2.getFontMetrics().stringWidth(pName);

		BufferedImage ironIcon = getNativeIronmanIcon(edition.getAccountType());
		if (ironIcon != null)
		{
			int iconW = ironIcon.getWidth();
			int iconH = ironIcon.getHeight();
			int totalW = iconW + 3 + nameW;
			int startX = cx - totalW / 2;
			g2.drawImage(ironIcon, startX, nameY - iconH + 1, null);
			g2.setColor(nameCol);
			g2.drawString(pName, startX + iconW + 3, nameY);
		}
		else
		{
			// Non-Ironman (Main): NO icon/dot at all — just clean name!
			g2.setColor(nameCol);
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
	// TIMING, STAMPS & VISUAL HELPERS
	// ========================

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
	 * Quiet printed editorial rubber ink stamp for Rare editions (already inked on the paper, no slam/shake).
	 */
	private void drawRareInkStamp(Graphics2D g2, int sx, int sy, Font fSmall)
	{
		drawEditorialInkStamp(
			g2,
			sx,
			sy,
			fSmall,
			"VERIFIED",
			DropTier.RARE.getStampLabel(),
			new Color(0x1D, 0x4E, 0xD8, 155),
			new Color(0x1D, 0x4E, 0xD8, 110),
			new Color(0x1E, 0x3A, 0x8A, 185),
			new Color(0x1D, 0x4E, 0xD8, 150)
		);
	}

	/**
	 * Blood-crimson rubber bounty stamp for Rare Wilderness Wanted Posters.
	 */
	private void drawWantedInkStamp(Graphics2D g2, int sx, int sy, Font fSmall)
	{
		drawEditorialInkStamp(
			g2,
			sx,
			sy,
			fSmall,
			"BOUNTY",
			"CLAIMED",
			new Color(0x8B, 0x11, 0x11, 175),
			new Color(0x8B, 0x11, 0x11, 125),
			new Color(0x7F, 0x1D, 0x1D, 210),
			new Color(0x99, 0x1B, 0x1B, 180)
		);
	}

	private static void drawEditorialInkStamp(
		Graphics2D g2,
		int sx,
		int sy,
		Font fSmall,
		String topLine,
		String bottomLine,
		Color outerBorder,
		Color innerBorder,
		Color topInk,
		Color bottomInk
	)
	{
		AffineTransform before = g2.getTransform();
		g2.translate(sx, sy);
		g2.rotate(-0.16);

		g2.setColor(outerBorder);
		g2.setStroke(new BasicStroke(1.6f));
		g2.drawRect(-31, -12, 62, 24);
		g2.setColor(innerBorder);
		g2.setStroke(new BasicStroke(0.9f));
		g2.drawRect(-28, -9, 56, 18);

		g2.setFont(fSmall);
		g2.setColor(topInk);
		drawCenteredString(g2, topLine, 0, -1);
		g2.setColor(bottomInk);
		drawCenteredString(g2, bottomLine, 0, 8);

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

	private static final class EntranceTransform
	{
		final double animScale;
		final double angle;
		final double slideY;
		final float enterAlpha;
		final double jx;
		final double jy;

		EntranceTransform(double animScale, double angle, double slideY, float enterAlpha, double jx, double jy)
		{
			this.animScale = animScale;
			this.angle = angle;
			this.slideY = slideY;
			this.enterAlpha = enterAlpha;
			this.jx = jx;
			this.jy = jy;
		}
	}

	private static final class SkinColors
	{
		final Color paperTop;
		final Color paperBottom;
		final Color inkMain;
		final Color inkMuted;
		final Color borderOuter;
		final Color borderInner;
		final Color mastheadTitleCol;
		final Color mastheadRuleCol;
		final Color headlineCol;
		final Color valueCol;
		final Color dividerCol;
		final Color tickerBg;
		final Color skullBoneCol;

		private SkinColors(
			Color paperTop,
			Color paperBottom,
			Color inkMain,
			Color inkMuted,
			Color borderOuter,
			Color borderInner,
			Color mastheadTitleCol,
			Color mastheadRuleCol,
			Color headlineCol,
			Color valueCol,
			Color dividerCol,
			Color tickerBg,
			Color skullBoneCol
		)
		{
			this.paperTop = paperTop;
			this.paperBottom = paperBottom;
			this.inkMain = inkMain;
			this.inkMuted = inkMuted;
			this.borderOuter = borderOuter;
			this.borderInner = borderInner;
			this.mastheadTitleCol = mastheadTitleCol;
			this.mastheadRuleCol = mastheadRuleCol;
			this.headlineCol = headlineCol;
			this.valueCol = valueCol;
			this.dividerCol = dividerCol;
			this.tickerBg = tickerBg;
			this.skullBoneCol = skullBoneCol;
		}

		static Color wantedLightValueColor(DropTier tier)
		{
			switch (tier)
			{
				case RARE:
					return new Color(0x16, 0x3A, 0x7A);
				case EPIC:
					return new Color(0x58, 0x1C, 0x87);
				case LEGENDARY:
					return new Color(0x8A, 0x2C, 0x00);
				case PET_UNTRADEABLE:
					return new Color(0x06, 0x5F, 0x46);
				default:
					return new Color(0x88, 0x13, 0x37);
			}
		}

		static SkinColors resolve(DropTier tier, boolean isDouble, boolean wantedPoster, Color liveGlow)
		{
			if (!wantedPoster)
			{
				Color innerRule = tier.isDarkEdition()
					? (tier == DropTier.PET_UNTRADEABLE ? new Color(0xEA, 0xB3, 0x08, 180) : liveGlow)
					: new Color(30, 22, 12, 115);
				Color mastRule = tier.isDarkEdition()
					? (tier == DropTier.PET_UNTRADEABLE ? new Color(0xEA, 0xB3, 0x08) : liveGlow)
					: tier.getInkMain();
				Color headline = isDouble
					? (tier.isDarkEdition() ? new Color(0xFD, 0xE0, 0x47) : tier.getAccent())
					: (tier.isDarkEdition() ? liveGlow : tier.getAccent());
				Color value = tier.isDarkEdition() ? tier.getGlow() : tier.getAccent();
				Color divider = tier.isDarkEdition() ? new Color(255, 240, 200, 52) : new Color(30, 22, 12, 66);
				Color ticker = tier.isDarkEdition() ? new Color(255, 240, 200, 30) : new Color(30, 22, 12, 30);
				return new SkinColors(
					tier.getPaperTop(),
					tier.getPaperBottom(),
					tier.getInkMain(),
					tier.getInkMuted(),
					tier.getBorderColor(),
					innerRule,
					tier.getInkMain(),
					mastRule,
					headline,
					value,
					divider,
					ticker,
					tier.getInkMain()
				);
			}

			if (tier == DropTier.MYTHIC)
			{
				return new SkinColors(
					new Color(0x2A, 0x16, 0x10),
					new Color(0x15, 0x0B, 0x08),
					new Color(0xFD, 0xED, 0xD3),
					new Color(0xD6, 0xBA, 0x96),
					new Color(0x9A, 0x34, 0x12),
					liveGlow,
					new Color(0xFD, 0xE6, 0x8A),
					liveGlow,
					isDouble ? new Color(0xFD, 0xE0, 0x47) : liveGlow,
					liveGlow,
					new Color(254, 215, 170, 56),
					new Color(254, 215, 170, 28),
					liveGlow
				);
			}

			if (tier == DropTier.PET_UNTRADEABLE)
			{
				Color emerald = new Color(0x6E, 0xE7, 0xB7);
				Color gold = new Color(0xEA, 0xB3, 0x08);
				return new SkinColors(
					new Color(0x13, 0x23, 0x1A),
					new Color(0x0A, 0x14, 0x0F),
					new Color(0xF3, 0xF8, 0xF1),
					new Color(0xB7, 0xD6, 0xC4),
					new Color(0xB4, 0x53, 0x09),
					new Color(0xEA, 0xB3, 0x08, 190),
					new Color(0xFD, 0xE6, 0x8A),
					gold,
					isDouble ? new Color(0xFD, 0xE0, 0x47) : emerald,
					emerald,
					new Color(234, 179, 8, 56),
					new Color(234, 179, 8, 28),
					emerald
				);
			}

			// Light Wilderness Wanted Poster: sun-baked weathered kraft parchment + blood-crimson WANTED ink
			return new SkinColors(
				new Color(0xCF, 0xA8, 0x75),
				new Color(0xAC, 0x82, 0x4C),
				new Color(0x1D, 0x10, 0x07),
				new Color(0x49, 0x2B, 0x16),
				new Color(0x3B, 0x1E, 0x0C),
				new Color(0x73, 0x3A, 0x18),
				new Color(0x7A, 0x0E, 0x0E),
				new Color(0x3B, 0x1E, 0x0C),
				new Color(0x8A, 0x11, 0x11),
				wantedLightValueColor(tier),
				new Color(48, 24, 10, 82),
				new Color(48, 24, 10, 38),
				new Color(0xF6, 0xEB, 0xD4)
			);
		}
	}

	private static final class PressVisualProfile
	{
		final DropTier tier;
		final boolean isDouble;
		final boolean compactWilderness;
		final boolean wantedPoster;
		final long landMs;
		final long stampMs;
		final double stampJolt;
		final boolean hasWaxSeal;
		final boolean heavySlam;
		final boolean prismaticGlow;
		final boolean screenAura;
		final boolean outerGlow;
		final boolean shimmer;
		final int coinCount;
		final int fireworkWaves;
		final boolean dualFireworks;
		final BufferedImage sealImage;
		final Color waxPuffColor;
		final boolean goldWaxPuff;
		final String bannerText;
		final Color bannerColor;

		private PressVisualProfile(
			DropTier tier,
			boolean isDouble,
			boolean compactWilderness,
			boolean wantedPoster,
			long landMs,
			long stampMs,
			double stampJolt,
			boolean hasWaxSeal,
			boolean heavySlam,
			boolean prismaticGlow,
			boolean screenAura,
			boolean outerGlow,
			boolean shimmer,
			int coinCount,
			int fireworkWaves,
			boolean dualFireworks,
			BufferedImage sealImage,
			Color waxPuffColor,
			boolean goldWaxPuff,
			String bannerText,
			Color bannerColor
		)
		{
			this.tier = tier;
			this.isDouble = isDouble;
			this.compactWilderness = compactWilderness;
			this.wantedPoster = wantedPoster;
			this.landMs = landMs;
			this.stampMs = stampMs;
			this.stampJolt = stampJolt;
			this.hasWaxSeal = hasWaxSeal;
			this.heavySlam = heavySlam;
			this.prismaticGlow = prismaticGlow;
			this.screenAura = screenAura;
			this.outerGlow = outerGlow;
			this.shimmer = shimmer;
			this.coinCount = coinCount;
			this.fireworkWaves = fireworkWaves;
			this.dualFireworks = dualFireworks;
			this.sealImage = sealImage;
			this.waxPuffColor = waxPuffColor;
			this.goldWaxPuff = goldWaxPuff;
			this.bannerText = bannerText;
			this.bannerColor = bannerColor;
		}

		static PressVisualProfile resolve(
			DropTier tier,
			boolean isDouble,
			boolean compactWilderness,
			boolean wantedPoster,
			BufferedImage crimsonSeal,
			BufferedImage emeraldSeal
		)
		{
			boolean highTierOrDouble = tier.getIntensity() >= DropTier.LEGENDARY.getIntensity() || isDouble;
			boolean heavySlam = isDouble || tier == DropTier.MYTHIC;
			boolean emerald = tier.isEmeraldSeal() && !isDouble;
			String bannerText;
			Color bannerColor;
			if (wantedPoster)
			{
				if (isDouble)
				{
					bannerText = "★ DOUBLE WILDERNESS BOUNTY • EXTRA! ★";
					bannerColor = new Color(0x7F, 0x1D, 0x1D);
				}
				else
				{
					switch (tier)
					{
						case MYTHIC:
							bannerText = "★ HIGH-RISK BOUNTY • BANK IMMEDIATELY! ★";
							bannerColor = new Color(0x7F, 0x1D, 0x1D);
							break;
						case PET_UNTRADEABLE:
							bannerText = "★ PRICELESS WILDERNESS RELIC • BOUNTY ★";
							bannerColor = new Color(0x06, 0x5F, 0x46);
							break;
						case LEGENDARY:
							bannerText = "★ GOLDEN BOUNTY NOTICE • EXTRA! ★";
							bannerColor = new Color(0x7C, 0x2D, 0x12);
							break;
						case EPIC:
							bannerText = "WILDERNESS BOUNTY BOARD • FEROX ENCLAVE";
							bannerColor = new Color(0x4A, 0x1D, 0x1F);
							break;
						default:
							bannerText = null;
							bannerColor = new Color(0x3B, 0x1E, 0x0C);
							break;
					}
				}
			}
			else
			{
				bannerText = isDouble
					? "★ EXTRA! EXTRA! DOUBLE JACKPOT SPECIAL EDITION ★"
					: tier.getEditionBanner();
				bannerColor = isDouble
					? new Color(0x88, 0x13, 0x37)
					: (tier.isDarkEdition() ? tier.getAccent() : tier.getBorderColor());
			}

			return new PressVisualProfile(
				tier,
				isDouble,
				compactWilderness,
				wantedPoster,
				compactWilderness ? 260L : landingDurationFor(tier, isDouble),
				compactWilderness ? 560L : stampDelayFor(tier, isDouble),
				stampJoltFor(tier, isDouble),
				isDouble || tier != DropTier.RARE,
				heavySlam,
				tier.isPrismatic() || isDouble,
				!compactWilderness && highTierOrDouble,
				highTierOrDouble,
				tier.isShimmer() || isDouble,
				compactWilderness ? 0 : (isDouble ? 56 : tier.getCoinCount()),
				compactWilderness ? 0 : (isDouble ? 6 : tier.getFireworkWaves()),
				highTierOrDouble,
				emerald ? emeraldSeal : crimsonSeal,
				emerald ? new Color(0x10, 0xB9, 0x81) : new Color(0xDC, 0x26, 0x26),
				heavySlam,
				bannerText,
				bannerColor
			);
		}
	}
}
