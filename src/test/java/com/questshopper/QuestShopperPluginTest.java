package com.questshopper;

import net.runelite.client.RuneLite;
import net.runelite.client.externalplugins.ExternalPluginManager;

/** Launches RuneLite with this plugin loaded, for ./gradlew run. */
public class QuestShopperPluginTest
{
	public static void main(String[] args) throws Exception
	{
		ExternalPluginManager.loadBuiltin(QuestShopperPlugin.class);
		RuneLite.main(args);
	}
}
