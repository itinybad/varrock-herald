package com.tinybad.varrockherald;

import java.io.File;
import java.util.concurrent.ScheduledExecutorService;
import javax.inject.Inject;
import javax.inject.Singleton;
import lombok.extern.slf4j.Slf4j;
import net.runelite.client.RuneLite;
import net.runelite.client.audio.AudioPlayer;

@Slf4j
@Singleton
public class HeraldSoundPlayer
{
	public static final File CUSTOM_SOUNDS_DIR = new File(new File(RuneLite.RUNELITE_DIR, "varrock-herald"), "sounds");

	private final AudioPlayer audioPlayer;
	private final VarrockHeraldConfig config;
	private final ScheduledExecutorService executor;

	@Inject
	public HeraldSoundPlayer(AudioPlayer audioPlayer, VarrockHeraldConfig config, ScheduledExecutorService executor)
	{
		this.audioPlayer = audioPlayer;
		this.config = config;
		this.executor = executor;
	}

	public void playTierFanfare(DropTier tier, boolean isDouble)
	{
		if (!config.enableSound() || config.soundVolume() <= 0)
		{
			return;
		}
		String fileName = isDouble ? "mythic.wav" : tier.getSoundResource();
		playSoundFile(fileName);
	}

	public void playWaxStamp()
	{
		if (!config.enableSound() || config.soundVolume() <= 0)
		{
			return;
		}
		playSoundFile("stamp.wav");
	}

	private void playSoundFile(String fileName)
	{
		float gainDb = volumeToDecibels(config.soundVolume());
		String resourcePath = "sounds/" + fileName;
		executor.execute(() ->
		{
			try
			{
				File customFile = new File(CUSTOM_SOUNDS_DIR, fileName);
				if (customFile.isFile() && customFile.canRead())
				{
					audioPlayer.play(customFile, gainDb);
				}
				else
				{
					audioPlayer.play(VarrockHeraldPlugin.class, resourcePath, gainDb);
				}
			}
			catch (Exception ex)
			{
				log.debug("Failed to play Varrock Herald sound {}", resourcePath, ex);
			}
		});
	}

	private static float volumeToDecibels(int volumePercent)
	{
		int clamped = Math.max(1, Math.min(100, volumePercent));
		return (float) (20.0 * Math.log10(clamped / 100.0));
	}
}
