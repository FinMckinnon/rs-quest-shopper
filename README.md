# Quest Shopper

A RuneLite sidebar plugin. Tick the quests you plan to do and it builds one shopping list, laid out as a route.

- Every item the quests need, read from their OSRS Wiki pages. Amounts add up across quests, except tools and gear, which you only need one of
- Checked against your bank, inventory and worn items (open the bank once; it's remembered per account)
- Skill levels you're still missing, and items the quests hand you themselves
- Items grouped into numbered stops, starting from where you're standing. Press **Refresh route** after moving
- Every other place to get each item under **Other places**: shops with prices, ground spawns, rocks and trees, and monster drops with their rates and where to kill them. **Use** moves the item there
- **Buy on GE** moves an item to the Grand Exchange list at the bottom, with a gold total. Rare drops, far-off places and shops dearer than the GE start there
- **Cheaper to make** when an item's materials cost less than buying it, with **Make instead**
- "Any type" items like nails or a pickaxe pick the cheapest type you can use
- Shops in guilds or behind quests are only suggested if you meet their requirements
- Numbered pins on the world map for each stop
- Finished quests drop off the list on their own

If the [Shortest Path](https://github.com/Skretzo/shortest-path) plugin is installed, routes use real walking distances: around walls and rivers, through agility shortcuts you have the level for, and with the teleports you've enabled there. Without it, distances are straight lines.

Data comes from the OSRS Wiki API, only when you press **Build shopping list**: quest pages, item pages, shop and monster pages, and the wiki's `storeline` and `dropsline` buckets. GE prices come from RuneLite.

## Running it

Needs Java 11 or newer.

```
./gradlew run
```

Opens a development RuneLite client with the plugin loaded. To log in with a Jagex account, see https://github.com/runelite/runelite/wiki/Using-Jagex-Accounts

```
./gradlew test
```

## Code

| File | What it does |
|---|---|
| `QuestShopperPlugin` | RuneLite side: events, prices, quest states, requirements |
| `OwnedItems` | What's in your bank, inventory and worn equipment |
| `QuestLookup` | Reads the picked quests and everything about their items from the wiki |
| `WikiClient` | Wiki API requests |
| `WikiParser` | Quest pages, item lists, recipes, item types |
| `SourceParser` | Shops, drops, spawns, rocks and trees, map positions, locked shops |
| `Planner` | Chooses where to get each item and orders the stops |
| `Walking` | Walking distances from Shortest Path |
| `ShopperPanel`, `Widgets` | The sidebar |
| `MapPins` | Numbered pins on the world map |

## Known limits

- Respawn times aren't on the wiki, so spawns are judged by how many spots there are
- Only the 5 most likely monsters per item are looked up
- Guild requirements the wiki writes as free text (a combined level, a quest point total) can't be checked, so those shops keep a "may be locked" warning
- The plugin contacts oldschool.runescape.wiki when you press the button. Plugin Hub reviewers may ask for that to be noted in the description
