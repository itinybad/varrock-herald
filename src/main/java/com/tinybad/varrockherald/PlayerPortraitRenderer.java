package com.tinybad.varrockherald;

import java.awt.image.BufferedImage;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.runelite.api.Animation;
import net.runelite.api.Client;
import net.runelite.api.Model;
import net.runelite.api.Player;
import net.runelite.api.TextureProvider;

/**
 * Software Z-buffered Gouraud 3D rasterizer that captures a crisp, transparent-background
 * front-page portrait directly from the local player's live OSRS 3D {@link Model},
 * posed at hand-tuned OSRS emote frames.
 */
@Slf4j
public final class PlayerPortraitRenderer
{
	private static final int[] HSL_TO_RGB = buildOsrsColorPalette(0.68);
	private static final int SSAA = 2;
	private static final int BOTTOM_FEATHER_PX = 16; // 16px on 240x280 image (~7px on screen)
	private static final Map<Integer, Integer> TEXTURE_COLOR_CACHE = new HashMap<>();

	private PlayerPortraitRenderer()
	{
	}

	@Getter
	@RequiredArgsConstructor
	public enum PortraitEmote
	{
		JOG("Jog", 2764, 9, 48, 7, 1.3, 13, 0, 0),
		FLEX("Flex", 8917, 24, 20, 7, 1.3, 24, 11, 0),
		PANIC("Panic", 2105, 15, 25, 7, 1.3, -5, 6, 0),
		SALUTE("Salute", 2112, 4, 0, 7, 1.3, -5, 0, 0),
		RASPBERRY("Raspberry", 2110, 20, 4, 5, 1.3, -4, 5, 0),
		ZOMBIE_DANCE("Zombie Dance", 3543, 33, 4, 5, 1.3, 33, -14, 0),
		SLAP_HEAD("Slap Head", 4275, 2, 20, 7, 1.3, 0, 0, 0),
		CURRENT_POSE("Current Model Pose", -1, 0, 20, 7, 1.3, 0, 0, 0),
		CUSTOM("Custom Anim ID", -3, 0, 20, 7, 1.3, 0, 0, 0);

		private final String label;
		private final int animationId;
		private final int frameIndex;
		private final int yawDeg;
		private final int pitchDeg;
		private final double zoom;
		private final int cameraOffsetY;
		private final int portraitOffsetX;
		private final int portraitOffsetY;

		@Override
		public String toString()
		{
			return label;
		}
	}

	public static int getAnimationFrameCount(Client client, int animationId)
	{
		if (client == null || animationId < 0)
		{
			return 1;
		}
		try
		{
			Animation anim = client.loadAnimation(animationId);
			return (anim != null && anim.getNumFrames() > 0) ? anim.getNumFrames() : 1;
		}
		catch (Exception ex)
		{
			return 1;
		}
	}

	/**
	 * Must be called on the RuneLite client thread. Captures a crisp static portrait using the
	 * emote preset's hand-tuned camera angles and frame without altering the player's live world pose.
	 */
	public static BufferedImage capturePresetPortrait(
		Client client,
		Player player,
		int width,
		int height,
		PortraitEmote emote,
		int customAnimId,
		int customFrame
	)
	{
		if (player == null || emote == null)
		{
			return null;
		}

		int animId = (emote == PortraitEmote.CUSTOM) ? customAnimId : emote.getAnimationId();
		int frameIdx = (emote == PortraitEmote.CUSTOM) ? Math.max(0, customFrame) : emote.getFrameIndex();

		return captureExactFrame(
			client,
			player,
			width,
			height,
			emote.getYawDeg(),
			emote.getPitchDeg(),
			emote.getZoom(),
			emote.getCameraOffsetY(),
			animId,
			frameIdx
		);
	}

	public static BufferedImage captureExactFrame(
		Client client,
		Player player,
		int width,
		int height,
		int yawDeg,
		int pitchDeg,
		double zoom,
		int cameraOffsetY,
		int animationId,
		int exactFrame
	)
	{
		if (player == null)
		{
			return null;
		}

		if (animationId < 0)
		{
			Model liveModel = player.getModel();
			if (liveModel == null)
			{
				return null;
			}
			Bounds ref = computeBounds(liveModel);
			return ref == null ? null : rasterizeSupersampled(client, liveModel, ref, width, height, yawDeg, pitchDeg, zoom, cameraOffsetY);
		}

		int totalFrames = getAnimationFrameCount(client, animationId);
		int clampedFrame = Math.max(0, Math.min(totalFrames - 1, exactFrame));

		int savedAnim = player.getAnimation();
		int savedAnimFrame = player.getAnimationFrame();
		int savedPose = player.getPoseAnimation();
		int savedPoseFrame = player.getPoseAnimationFrame();

		try
		{
			Model refModel = getPosedModel(player, animationId, 0);
			if (refModel == null)
			{
				return null;
			}
			Bounds refBounds = computeBounds(refModel);
			if (refBounds == null)
			{
				return null;
			}
			Model posed = (clampedFrame == 0) ? refModel : getPosedModel(player, animationId, clampedFrame);
			return rasterizeSupersampled(client, posed, refBounds, width, height, yawDeg, pitchDeg, zoom, cameraOffsetY);
		}
		catch (Exception ex)
		{
			log.debug("Failed to capture frame {} of anim {}", clampedFrame, animationId, ex);
			return null;
		}
		finally
		{
			player.setAnimation(savedAnim);
			player.setAnimationFrame(savedAnimFrame);
			player.setPoseAnimation(savedPose);
			player.setPoseAnimationFrame(savedPoseFrame);
		}
	}

	private static Model getPosedModel(Player player, int animationId, int frame)
	{
		player.setAnimation(animationId);
		player.setAnimationFrame(frame);
		player.setPoseAnimation(-1);
		player.setPoseAnimationFrame(0);
		return player.getModel();
	}

	private static Bounds computeBounds(Model model)
	{
		int vCount = model.getVerticesCount();
		float[] vx = model.getVerticesX();
		float[] vy = model.getVerticesY();
		float[] vz = model.getVerticesZ();
		if (vCount <= 0 || vx == null || vy == null || vz == null)
		{
			return null;
		}
		float minX = Float.MAX_VALUE, maxX = -Float.MAX_VALUE;
		float minY = Float.MAX_VALUE, maxY = -Float.MAX_VALUE;
		float minZ = Float.MAX_VALUE, maxZ = -Float.MAX_VALUE;
		for (int i = 0; i < vCount; i++)
		{
			if (vx[i] < minX) minX = vx[i];
			if (vx[i] > maxX) maxX = vx[i];
			if (vy[i] < minY) minY = vy[i];
			if (vy[i] > maxY) maxY = vy[i];
			if (vz[i] < minZ) minZ = vz[i];
			if (vz[i] > maxZ) maxZ = vz[i];
		}
		return new Bounds(minX, maxX, minY, maxY, minZ, maxZ);
	}

	/**
	 * Renders at 2x supersampled resolution (4x anti-aliasing), downsamples with premultiplied-alpha
	 * box filtering, and applies a gentle 16px bottom alpha feather so legs/capes blend naturally into parchment.
	 */
	private static BufferedImage rasterizeSupersampled(
		Client client,
		Model model,
		Bounds ref,
		int outWidth,
		int outHeight,
		int yawDeg,
		int pitchDeg,
		double zoom,
		int cameraOffsetY
	)
	{
		int hiW = outWidth * SSAA;
		int hiH = outHeight * SSAA;
		int[] hiPixels = rasterizePixels(client, model, ref, hiW, hiH, yawDeg, pitchDeg, zoom, cameraOffsetY);
		if (hiPixels == null)
		{
			return null;
		}

		int[] outPixels = new int[outWidth * outHeight];
		int samples = SSAA * SSAA;

		// Pass 1: crisp 2x SSAA downsample with mild contrast boost (keeps edges razor-sharp instead of mushy)
		for (int oy = 0; oy < outHeight; oy++)
		{
			int baseY = oy * SSAA;
			int outRow = oy * outWidth;
			for (int ox = 0; ox < outWidth; ox++)
			{
				int baseX = ox * SSAA;
				int sumA = 0, sumR = 0, sumG = 0, sumB = 0;
				for (int sy = 0; sy < SSAA; sy++)
				{
					int hiRow = (baseY + sy) * hiW + baseX;
					for (int sx = 0; sx < SSAA; sx++)
					{
						int argb = hiPixels[hiRow + sx];
						int a = (argb >>> 24) & 0xFF;
						if (a > 0)
						{
							sumA += a;
							sumR += ((argb >> 16) & 0xFF) * a;
							sumG += ((argb >> 8) & 0xFF) * a;
							sumB += (argb & 0xFF) * a;
						}
					}
				}

				if (sumA > 0)
				{
					int avgA = Math.round(sumA / (float) samples);
					// Harden edge alpha slightly so silhouette looks solid & crisp, not translucent/ghostly
					if (avgA > 140)
					{
						avgA = 255;
					}
					int r = enhanceContrast(sumR / sumA);
					int g = enhanceContrast(sumG / sumA);
					int b = enhanceContrast(sumB / sumA);
					outPixels[outRow + ox] = (avgA << 24) | (r << 16) | (g << 8) | b;
				}
			}
		}

		// Pass 2: Crisp OSRS-style dark ink silhouette outline (2px at 240x280 -> ~1px on screen) so character pops like an item sprite!
		int[] finalPixels = Arrays.copyOf(outPixels, outPixels.length);
		final int outlineR = 0x1A, outlineG = 0x13, outlineB = 0x0B;
		for (int y = 1; y < outHeight - 1; y++)
		{
			int row = y * outWidth;
			for (int x = 1; x < outWidth - 1; x++)
			{
				int a = (outPixels[row + x] >>> 24) & 0xFF;
				if (a >= 160)
				{
					continue;
				}
				// Check 4-neighbors (and 2px radius for crisp 1px screen outline)
				boolean nearOpaque =
					((outPixels[row + x - 1] >>> 24) & 0xFF) >= 180
					|| ((outPixels[row + x + 1] >>> 24) & 0xFF) >= 180
					|| ((outPixels[(y - 1) * outWidth + x] >>> 24) & 0xFF) >= 180
					|| ((outPixels[(y + 1) * outWidth + x] >>> 24) & 0xFF) >= 180;
				if (nearOpaque)
				{
					int outA = Math.max(a, 215);
					finalPixels[row + x] = (outA << 24) | (outlineR << 16) | (outlineG << 8) | outlineB;
				}
			}
		}

		// Pass 3: Soft bottom feathering so legs/capes still blend seamlessly into the aged parchment!
		for (int oy = Math.max(0, outHeight - BOTTOM_FEATHER_PX); oy < outHeight; oy++)
		{
			int distFromBottom = (outHeight - 1) - oy;
			float t = (float) distFromBottom / (float) BOTTOM_FEATHER_PX;
			float feather = t * t * (3.0f - 2.0f * t);
			int row = oy * outWidth;
			for (int ox = 0; ox < outWidth; ox++)
			{
				int argb = finalPixels[row + ox];
				int a = (argb >>> 24) & 0xFF;
				if (a > 0)
				{
					int na = Math.round(a * feather);
					finalPixels[row + ox] = (na << 24) | (argb & 0x00FFFFFF);
				}
			}
		}

		BufferedImage img = new BufferedImage(outWidth, outHeight, BufferedImage.TYPE_INT_ARGB);
		img.setRGB(0, 0, outWidth, outHeight, finalPixels, 0, outWidth);
		return img;
	}

	private static int enhanceContrast(int channel)
	{
		// Gentle S-curve contrast boost (+14%) so gear & face details look punchy on warm parchment
		double centered = (channel - 120.0) * 1.14 + 116.0;
		return clampByte((int) Math.round(centered));
	}

	private static int[] rasterizePixels(
		Client client,
		Model model,
		Bounds ref,
		int width,
		int height,
		int yawDeg,
		int pitchDeg,
		double zoom,
		int cameraOffsetY
	)
	{
		if (model == null)
		{
			return null;
		}

		int vCount = model.getVerticesCount();
		int fCount = model.getFaceCount();
		if (vCount <= 0 || fCount <= 0)
		{
			return null;
		}

		float[] vx = model.getVerticesX();
		float[] vy = model.getVerticesY();
		float[] vz = model.getVerticesZ();
		int[] fi1 = model.getFaceIndices1();
		int[] fi2 = model.getFaceIndices2();
		int[] fi3 = model.getFaceIndices3();
		int[] fc1 = model.getFaceColors1();
		int[] fc2 = model.getFaceColors2();
		int[] fc3 = model.getFaceColors3();
		byte[] alpha = model.getFaceTransparencies();
		short[] textures = model.getFaceTextures();
		TextureProvider texProvider = client != null ? client.getTextureProvider() : null;

		if (vx == null || vy == null || vz == null || fi1 == null || fi2 == null || fi3 == null || fc1 == null || fc2 == null || fc3 == null)
		{
			return null;
		}

		float totalH = Math.max(40f, ref.maxY - ref.minY);
		float centerX = (ref.minX + ref.maxX) * 0.5f;
		float centerZ = (ref.minZ + ref.maxZ) * 0.5f;

		float focusTopY = ref.minY - totalH * 0.22f;
		float focusSpanY = totalH * 0.82f;
		float focusCenterY = focusTopY + focusSpanY * 0.5f + cameraOffsetY;

		double yawRad = Math.toRadians(yawDeg);
		double pitchRad = Math.toRadians(pitchDeg);
		double cosY = Math.cos(yawRad);
		double sinY = Math.sin(yawRad);
		double cosP = Math.cos(pitchRad);
		double sinP = Math.sin(pitchRad);

		float camDist = 420f;
		float safeZoom = (float) Math.max(0.3, Math.min(3.0, zoom));
		float focal = (height * 0.90f * safeZoom) * (camDist / focusSpanY);

		float[] sx = new float[vCount];
		float[] sy = new float[vCount];
		float[] sz = new float[vCount];

		float halfW = width * 0.5f;
		float halfH = height * 0.5f;

		for (int i = 0; i < vCount; i++)
		{
			float px = vx[i] - centerX;
			float py = vy[i] - focusCenterY;
			float pz = vz[i] - centerZ;

			float rx = (float) (px * cosY - pz * sinY);
			float rz = (float) (px * sinY + pz * cosY);

			float ry = (float) (py * cosP - rz * sinP);
			float rzp = (float) (py * sinP + rz * cosP);

			float depth = camDist + rzp;
			if (depth < 16f)
			{
				depth = 16f;
			}
			float inv = focal / depth;
			sx[i] = halfW - rx * inv;
			sy[i] = halfH + ry * inv;
			sz[i] = depth;
		}

		int[] pixels = new int[width * height];
		float[] zbuf = new float[width * height];
		Arrays.fill(zbuf, Float.MAX_VALUE);

		for (int f = 0; f < fCount; f++)
		{
			int c3Raw = fc3[f];
			if (c3Raw == -2)
			{
				continue;
			}

			int alphaByte = (alpha != null && f < alpha.length) ? (alpha[f] & 0xFF) : 0;
			if (alphaByte >= 245)
			{
				continue;
			}
			int outAlpha = 255 - alphaByte;

			int i1 = fi1[f];
			int i2 = fi2[f];
			int i3 = fi3[f];
			if (i1 < 0 || i1 >= vCount || i2 < 0 || i2 >= vCount || i3 < 0 || i3 >= vCount)
			{
				continue;
			}

			float x1 = sx[i1], y1 = sy[i1], z1 = sz[i1];
			float x2 = sx[i2], y2 = sy[i2], z2 = sz[i2];
			float x3 = sx[i3], y3 = sy[i3], z3 = sz[i3];

			float area = (x2 - x1) * (y3 - y1) - (x3 - x1) * (y2 - y1);
			if (Math.abs(area) < 0.05f)
			{
				continue;
			}

			int texId = (textures != null && f < textures.length) ? textures[f] : -1;
			int rgb1, rgb2, rgb3;
			if (texId != -1 && texProvider != null)
			{
				int baseTexRgb = resolveTextureRgb(texProvider, texId);
				rgb1 = shadeTextureRgb(baseTexRgb, fc1[f]);
				rgb2 = (c3Raw == -1) ? rgb1 : shadeTextureRgb(baseTexRgb, fc2[f]);
				rgb3 = (c3Raw == -1) ? rgb1 : shadeTextureRgb(baseTexRgb, c3Raw);
			}
			else
			{
				rgb1 = hslToRgb(fc1[f]);
				rgb2 = (c3Raw == -1) ? rgb1 : hslToRgb(fc2[f]);
				rgb3 = (c3Raw == -1) ? rgb1 : hslToRgb(c3Raw);
			}

			rasterizeTriangle(
				pixels, zbuf, width, height,
				x1, y1, z1, rgb1,
				x2, y2, z2, rgb2,
				x3, y3, z3, rgb3,
				area, outAlpha
			);
		}

		return pixels;
	}

	private static int resolveTextureRgb(TextureProvider provider, int texId)
	{
		Integer cached = TEXTURE_COLOR_CACHE.get(texId);
		if (cached != null)
		{
			return cached;
		}
		int rgb = 0xB86A30;
		boolean resolved = false;
		try
		{
			int[] texPixels = provider.load(texId);
			if (texPixels != null && texPixels.length > 0)
			{
				long sr = 0, sg = 0, sb = 0, cnt = 0;
				int step = Math.max(1, texPixels.length / 256);
				for (int i = 0; i < texPixels.length; i += step)
				{
					int p = texPixels[i];
					if (p != 0)
					{
						sr += (p >> 16) & 0xFF;
						sg += (p >> 8) & 0xFF;
						sb += p & 0xFF;
						cnt++;
					}
				}
				if (cnt > 0)
				{
					rgb = ((int) (sr / cnt) << 16) | ((int) (sg / cnt) << 8) | (int) (sb / cnt);
					resolved = true;
				}
			}
			else
			{
				int defHsl = provider.getDefaultColor(texId);
				if (defHsl > 0 && defHsl < HSL_TO_RGB.length)
				{
					rgb = HSL_TO_RGB[defHsl];
				}
			}
		}
		catch (Exception ignored)
		{
		}
		if (resolved)
		{
			TEXTURE_COLOR_CACHE.put(texId, rgb);
		}
		return rgb;
	}

	private static int shadeTextureRgb(int baseRgb, int faceLumHsl)
	{
		// In OSRS textured faces, faceColors stores brightness (0..127)
		int lum = faceLumHsl & 0x7F;
		float factor = Math.max(0.32f, Math.min(1.25f, (lum / 96.0f)));
		int r = clampByte(Math.round(((baseRgb >> 16) & 0xFF) * factor));
		int g = clampByte(Math.round(((baseRgb >> 8) & 0xFF) * factor));
		int b = clampByte(Math.round((baseRgb & 0xFF) * factor));
		return (r << 16) | (g << 8) | b;
	}

	private static void rasterizeTriangle(
		int[] pixels,
		float[] zbuf,
		int width,
		int height,
		float x1, float y1, float z1, int rgb1,
		float x2, float y2, float z2, int rgb2,
		float x3, float y3, float z3, int rgb3,
		float area,
		int alpha
	)
	{
		int minX = Math.max(0, (int) Math.floor(Math.min(x1, Math.min(x2, x3))));
		int maxX = Math.min(width - 1, (int) Math.ceil(Math.max(x1, Math.max(x2, x3))));
		int minY = Math.max(0, (int) Math.floor(Math.min(y1, Math.min(y2, y3))));
		int maxY = Math.min(height - 1, (int) Math.ceil(Math.max(y1, Math.max(y2, y3))));

		if (minX > maxX || minY > maxY)
		{
			return;
		}

		int r1 = (rgb1 >> 16) & 0xFF, g1 = (rgb1 >> 8) & 0xFF, b1 = rgb1 & 0xFF;
		int r2 = (rgb2 >> 16) & 0xFF, g2 = (rgb2 >> 8) & 0xFF, b2 = rgb2 & 0xFF;
		int r3 = (rgb3 >> 16) & 0xFF, g3 = (rgb3 >> 8) & 0xFF, b3 = rgb3 & 0xFF;

		float invArea = 1.0f / area;

		for (int py = minY; py <= maxY; py++)
		{
			float fy = py + 0.5f;
			int row = py * width;
			for (int px = minX; px <= maxX; px++)
			{
				float fx = px + 0.5f;

				float w1 = ((x2 - fx) * (y3 - fy) - (x3 - fx) * (y2 - fy)) * invArea;
				if (w1 < 0f) continue;
				float w2 = ((x3 - fx) * (y1 - fy) - (x1 - fx) * (y3 - fy)) * invArea;
				if (w2 < 0f) continue;
				float w3 = 1.0f - w1 - w2;
				if (w3 < 0f) continue;

				float depth = w1 * z1 + w2 * z2 + w3 * z3;
				int idx = row + px;
				if (depth < zbuf[idx])
				{
					int r = clampByte((int) (w1 * r1 + w2 * r2 + w3 * r3));
					int g = clampByte((int) (w1 * g1 + w2 * g2 + w3 * g3));
					int b = clampByte((int) (w1 * b1 + w2 * b2 + w3 * b3));

					if (alpha >= 250)
					{
						zbuf[idx] = depth;
						pixels[idx] = (0xFF << 24) | (r << 16) | (g << 8) | b;
					}
					else
					{
						int dst = pixels[idx];
						int dstA = (dst >>> 24) & 0xFF;
						if (dstA == 0)
						{
							pixels[idx] = (alpha << 24) | (r << 16) | (g << 8) | b;
						}
						else
						{
							int invA = 255 - alpha;
							int dr = (dst >> 16) & 0xFF;
							int dg = (dst >> 8) & 0xFF;
							int db = dst & 0xFF;
							int nr = (r * alpha + dr * invA) / 255;
							int ng = (g * alpha + dg * invA) / 255;
							int nb = (b * alpha + db * invA) / 255;
							int na = Math.min(255, alpha + (dstA * invA) / 255);
							pixels[idx] = (na << 24) | (nr << 16) | (ng << 8) | nb;
						}
					}
				}
			}
		}
	}

	private static int hslToRgb(int hsl)
	{
		if (hsl < 0 || hsl >= HSL_TO_RGB.length)
		{
			return 0x808080;
		}
		return HSL_TO_RGB[hsl];
	}

	private static int clampByte(int v)
	{
		return v < 0 ? 0 : Math.min(255, v);
	}

	private static int[] buildOsrsColorPalette(double brightness)
	{
		int[] table = new int[65536];
		for (int i = 0; i < 65536; i++)
		{
			double hue = ((i >> 10) & 0x3F) / 64.0 + 0.0078125;
			double sat = ((i >> 7) & 0x07) / 8.0 + 0.0625;
			double lum = (i & 0x7F) / 128.0;

			double r = lum;
			double g = lum;
			double b = lum;

			if (sat != 0.0)
			{
				double q = lum < 0.5 ? lum * (1.0 + sat) : (lum + sat - lum * sat);
				double p = 2.0 * lum - q;
				r = hueToChannel(p, q, hue + 1.0 / 3.0);
				g = hueToChannel(p, q, hue);
				b = hueToChannel(p, q, hue - 1.0 / 3.0);
			}

			r = Math.pow(Math.max(0.0, Math.min(1.0, r)), brightness);
			g = Math.pow(Math.max(0.0, Math.min(1.0, g)), brightness);
			b = Math.pow(Math.max(0.0, Math.min(1.0, b)), brightness);

			int ri = (int) (r * 255.0);
			int gi = (int) (g * 255.0);
			int bi = (int) (b * 255.0);
			int rgb = (ri << 16) | (gi << 8) | bi;
			if (rgb == 0)
			{
				rgb = 1;
			}
			table[i] = rgb;
		}
		return table;
	}

	private static double hueToChannel(double p, double q, double t)
	{
		if (t < 0.0) t += 1.0;
		if (t > 1.0) t -= 1.0;
		if (t < 1.0 / 6.0) return p + (q - p) * 6.0 * t;
		if (t < 0.5) return q;
		if (t < 2.0 / 3.0) return p + (q - p) * (2.0 / 3.0 - t) * 6.0;
		return p;
	}

	private static final class Bounds
	{
		final float minX, maxX, minY, maxY, minZ, maxZ;

		Bounds(float minX, float maxX, float minY, float maxY, float minZ, float maxZ)
		{
			this.minX = minX; this.maxX = maxX;
			this.minY = minY; this.maxY = maxY;
			this.minZ = minZ; this.maxZ = maxZ;
		}
	}
}
