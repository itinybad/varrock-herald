package com.tinybad.varrockherald;

import java.awt.AlphaComposite;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.Shape;
import java.awt.geom.Ellipse2D;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Random;

/**
 * Self-contained celebratory particle system (flanking fireworks, spinning GP coins,
 * and wax seal slam puffs) rendered around The Varrock Herald overlay.
 */
final class HeraldParticleSystem
{
	private final Random rng = new Random();
	private final List<SparkParticle> fireworks = new ArrayList<>();
	private final List<CoinParticle> coins = new ArrayList<>();
	private final List<SparkParticle> waxPuffs = new ArrayList<>();

	void clear()
	{
		fireworks.clear();
		coins.clear();
		waxPuffs.clear();
	}

	boolean isEmpty()
	{
		return fireworks.isEmpty() && coins.isEmpty() && waxPuffs.isEmpty();
	}

	void spawnFirework(int x, int y, DropTier tier)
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
			fireworks.add(new SparkParticle(
				x,
				y,
				Math.cos(a) * s,
				Math.sin(a) * s,
				c,
				3 + rng.nextInt(3),
				1.0f,
				0.015f + rng.nextFloat() * 0.01f
			));
		}
	}

	void spawnCoins(int cx, int cy, int count, double scale)
	{
		double clampedScale = Math.max(0.55, scale);
		int minSpread = (int) Math.round(160.0 * clampedScale);
		int jitterSpread = Math.max(20, (int) Math.round(80.0 * clampedScale));
		int yRange = Math.max(24, (int) Math.round(80.0 * clampedScale));
		for (int i = 0; i < count; i++)
		{
			int side = rng.nextBoolean() ? 1 : -1;
			coins.add(new CoinParticle(
				cx + side * (minSpread + rng.nextInt(jitterSpread)),
				cy + rng.nextInt(yRange) - yRange / 2,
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

	void spawnWaxPuff(int x, int y, Color col)
	{
		for (int i = 0; i < 16; i++)
		{
			double a = (Math.PI * 2.0 * i) / 16.0 + rng.nextDouble() * 0.2;
			double s = 1.4 + rng.nextDouble() * 3.2;
			waxPuffs.add(new SparkParticle(x, y, Math.cos(a) * s, Math.sin(a) * s, col, 3, 1.0f, 0.04f));
		}
	}

	void updateAndDrawFireworks(Graphics2D g2, float step)
	{
		Iterator<SparkParticle> it = fireworks.iterator();
		while (it.hasNext())
		{
			SparkParticle p = it.next();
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

	void updateAndDrawCoins(Graphics2D g2, float step, int vh)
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

	void updateAndDrawWaxPuffs(Graphics2D g2, float step)
	{
		Iterator<SparkParticle> it = waxPuffs.iterator();
		while (it.hasNext())
		{
			SparkParticle w = it.next();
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

	private static final class SparkParticle
	{
		double x, y, vx, vy;
		final Color color;
		final int size;
		float life;
		final float decay;

		SparkParticle(double x, double y, double vx, double vy, Color color, int size, float life, float decay)
		{
			this.x = x;
			this.y = y;
			this.vx = vx;
			this.vy = vy;
			this.color = color;
			this.size = size;
			this.life = life;
			this.decay = decay;
		}
	}

	private static final class CoinParticle
	{
		double x, y, vx, vy, spin, vspin, size;
		float life;
		final float decay;

		CoinParticle(double x, double y, double vx, double vy, double spin, double vspin, double size, float life, float decay)
		{
			this.x = x;
			this.y = y;
			this.vx = vx;
			this.vy = vy;
			this.spin = spin;
			this.vspin = vspin;
			this.size = size;
			this.life = life;
			this.decay = decay;
		}
	}
}
