# Blindfold

This plugin allows hiding everything except the player character. It works best
in combination with a GPU plugin such as RuneLite's GPU plugin or 117 HD.

Without a GPU plugin, the game's own renderer cannot skip terrain or scenery, so
the 3D view is blacked out after it is drawn, except for the pixels covered by
your character (and NPCs and players, if Show Entities is on). Other overlays
still draw on top. In this mode terrain and scenery are only shown if both are
enabled, and projectiles, ground items and RuneLite objects cannot be shown.
