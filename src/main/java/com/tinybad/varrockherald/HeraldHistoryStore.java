package com.tinybad.varrockherald;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import javax.inject.Inject;
import javax.inject.Singleton;
import lombok.extern.slf4j.Slf4j;
import net.runelite.client.config.ConfigManager;

@Slf4j
@Singleton
public class HeraldHistoryStore
{
	private static final String HISTORY_KEY = "heraldHistoryJson";
	private static final String ISSUE_KEY = "heraldIssueCounter";
	private static final int MAX_ENTRIES = 35;
	private static final int DEFAULT_START_ISSUE = 1690;

	private static final Type LIST_TYPE = new TypeToken<List<HeraldEdition>>()
	{
	}.getType();

	private final ConfigManager configManager;
	private final Gson gson;

	private final List<HeraldEdition> editions = new ArrayList<>();
	private int issueCounter = DEFAULT_START_ISSUE;

	@Inject
	public HeraldHistoryStore(ConfigManager configManager, Gson gson)
	{
		this.configManager = configManager;
		this.gson = gson;
	}

	public synchronized void load()
	{
		editions.clear();
		String json = readConfigValue(HISTORY_KEY);
		if (json != null && !json.isEmpty())
		{
			try
			{
				List<HeraldEdition> parsed = gson.fromJson(json, LIST_TYPE);
				if (parsed != null)
				{
					for (HeraldEdition e : parsed)
					{
						if (isValidEdition(e))
						{
							editions.add(e);
						}
					}
				}
			}
			catch (Exception ex)
			{
				log.warn("Failed to parse Varrock Herald history JSON", ex);
			}
		}

		String issueStr = readConfigValue(ISSUE_KEY);
		if (issueStr != null && !issueStr.isEmpty())
		{
			try
			{
				issueCounter = Integer.parseInt(issueStr);
			}
			catch (NumberFormatException ignored)
			{
				issueCounter = DEFAULT_START_ISSUE;
			}
		}
		else
		{
			issueCounter = DEFAULT_START_ISSUE;
		}
	}

	public synchronized int peekNextIssueNumber()
	{
		return issueCounter + 1;
	}

	public synchronized int nextIssueNumber()
	{
		issueCounter++;
		writeConfigValue(ISSUE_KEY, String.valueOf(issueCounter));
		return issueCounter;
	}

	private static boolean isValidEdition(HeraldEdition e)
	{
		if (e == null || e.getPrimaryTier() == null || e.getDrops() == null || e.getDrops().isEmpty())
		{
			return false;
		}
		for (HeraldEdition.FeaturedDrop d : e.getDrops())
		{
			if (d == null || d.getTier() == null || d.getItemName() == null || d.getItemName().isBlank())
			{
				return false;
			}
		}
		return true;
	}

	private static final int MAX_CACHED_PORTRAITS = 10;

	public synchronized void record(HeraldEdition edition)
	{
		editions.add(0, edition);
		while (editions.size() > MAX_ENTRIES)
		{
			editions.remove(editions.size() - 1);
		}
		// Release portrait bitmaps on older archived entries to keep heap usage bounded (replay re-captures lazily)
		for (int i = MAX_CACHED_PORTRAITS; i < editions.size(); i++)
		{
			editions.get(i).setPortraitSnapshot(null);
		}
		save();
	}

	public synchronized void clear()
	{
		editions.clear();
		save();
	}

	public synchronized void persist()
	{
		save();
	}

	public synchronized List<HeraldEdition> getEditions()
	{
		return Collections.unmodifiableList(new ArrayList<>(editions));
	}

	public synchronized long getTotalFeaturedGp()
	{
		long sum = 0L;
		for (HeraldEdition e : editions)
		{
			sum += e.getCombinedValue();
		}
		return sum;
	}

	private void save()
	{
		try
		{
			writeConfigValue(HISTORY_KEY, gson.toJson(editions));
		}
		catch (Exception ex)
		{
			log.warn("Failed to persist Varrock Herald history", ex);
		}
	}

	private String readConfigValue(String key)
	{
		if (configManager.getRSProfileKey() != null)
		{
			return configManager.getRSProfileConfiguration(VarrockHeraldConfig.GROUP, key);
		}
		return configManager.getConfiguration(VarrockHeraldConfig.GROUP, key);
	}

	private void writeConfigValue(String key, String value)
	{
		if (configManager.getRSProfileKey() != null)
		{
			configManager.setRSProfileConfiguration(VarrockHeraldConfig.GROUP, key, value);
		}
		else
		{
			configManager.setConfiguration(VarrockHeraldConfig.GROUP, key, value);
		}
	}
}
