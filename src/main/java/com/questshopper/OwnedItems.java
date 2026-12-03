package com.questshopper;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.runelite.api.Item;
import net.runelite.api.ItemContainer;
import net.runelite.api.gameval.InventoryID;
import net.runelite.client.game.ItemManager;

/**
 * What the player owns across their bank, inventory and worn equipment. The bank is only seen while
 * it's open, so it's remembered per account. Client thread only.
 */
class OwnedItems
{
	private final ItemManager itemManager;
	private Map<Integer, Integer> bank = new HashMap<>();
	private Map<Integer, Integer> inventory = new HashMap<>();
	private Map<Integer, Integer> worn = new HashMap<>();
	private final Map<Integer, String> names = new HashMap<>(); // item id to lower case name

	OwnedItems(ItemManager itemManager)
	{
		this.itemManager = itemManager;
	}

	/**
	 * Takes in a changed container. Only the bank, inventory and worn equipment count; anything else
	 * (the GE, shops) is ignored. Returns true if what the player owns really changed.
	 */
	boolean update(int containerId, ItemContainer container)
	{
		Map<Integer, Integer> now = snapshot(container);
		if (containerId == InventoryID.BANK && !now.equals(bank))
		{
			bank = now;
			return true;
		}
		if (containerId == InventoryID.INV && !now.equals(inventory))
		{
			inventory = now;
			return true;
		}
		if (containerId == InventoryID.WORN && !now.equals(worn))
		{
			worn = now;
			return true;
		}
		return false;
	}

	/** Item id to quantity in the bank, for saving. */
	Map<Integer, Integer> bank()
	{
		return bank;
	}

	/** Restores the bank saved for this account. */
	void setBank(Map<Integer, Integer> saved)
	{
		bank = saved;
	}

	boolean bankSeen()
	{
		return !bank.isEmpty();
	}

	/** Lower case item name to quantity across the bank, inventory and worn equipment. */
	Map<String, Integer> all()
	{
		Map<String, Integer> have = new HashMap<>();
		for (Map<Integer, Integer> items : List.of(bank, inventory, worn))
		{
			items.forEach((itemId, qty) -> have.merge(nameOf(itemId), qty, Integer::sum));
		}
		return have;
	}

	void clear()
	{
		bank = new HashMap<>();
		inventory = new HashMap<>();
		worn = new HashMap<>();
		names.clear();
	}

	/** Item id to quantity in a container. Ids only, so it's cheap enough to run on every change. */
	private static Map<Integer, Integer> snapshot(ItemContainer container)
	{
		Map<Integer, Integer> out = new HashMap<>();
		if (container != null)
		{
			for (Item item : container.getItems())
			{
				if (item.getId() > 0 && item.getQuantity() > 0)
				{
					out.merge(item.getId(), item.getQuantity(), Integer::sum);
				}
			}
		}
		return out;
	}

	/** Lower case name of an item, with noted items named as the real item. Looked up once per id. */
	private String nameOf(int itemId)
	{
		return names.computeIfAbsent(itemId,
			id -> itemManager.getItemComposition(itemManager.canonicalize(id)).getName().toLowerCase());
	}
}
