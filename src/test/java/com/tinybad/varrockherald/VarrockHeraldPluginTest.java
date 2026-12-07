package com.tinybad.varrockherald;

import net.runelite.client.RuneLite;
import net.runelite.client.externalplugins.ExternalPluginManager;

public class VarrockHeraldPluginTest
{
	public static void main(String[] args) throws Exception
	{
		ExternalPluginManager.loadBuiltin(VarrockHeraldPlugin.class);
		RuneLite.main(args);
	}
}
