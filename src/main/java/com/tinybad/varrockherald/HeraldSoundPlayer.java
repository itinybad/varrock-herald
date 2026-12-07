package com.tinybad.varrockherald;

import java.util.concurrent.ScheduledExecutorService;
import javax.annotation.Nullable;
import javax.inject.Inject;
import javax.inject.Singleton;
import lombok.extern.slf4j.Slf4j;
import net.runelite.client.audio.AudioPlayer;
import net.runelite.client.util.Filepath;

@Slf4j
@Singleton
public class HeraldSoundPlayer
{
	private final AudioPlayer audioPlayer;
	private final VarrockHeraldConfig config;
	private final ScheduledExecutorService executor;
	private volatile Filepath customSoundsDir;

	@Inject
	public HeraldSoundPlayer(AudioPlayer audioPlayer, VarrockHeraldConfig config, ScheduledExecutorService executor)
	{
		this.audioPlayer = audioPlayer;
		this.config = config;
		this.executor = executor;
	}

	public void setCustomSoundsDir(@Nullable Filepath customSoundsDir)
	{
		this.customSoundsDir = customSoundsDir;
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
				Filepath soundsDir = customSoundsDir;
				Filepath customFile = soundsDir != null ? soundsDir.joinSegment(fileName) : null;
				if (customFile != null && customFile.isFile())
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
