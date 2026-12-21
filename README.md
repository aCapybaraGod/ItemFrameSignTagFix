# ItemFrameTagFix

A Paper 26.3 plugin that displays a resource-pack texture as RGB pixel text-display entities while a player looks at a tagged sign or item frame.

## Build

Either build your own, or use the build project.
Use JDK 25 and Maven, then run `mvn package`. The plugin JAR is created in `target/item-frame-tag-fix-1.0.2.jar`.

## Install and configure

1. Copy the JAR into the server's `plugins` folder and start the server once.
2. Put the server resource-pack ZIP in `plugins/ItemFrameTagFix/resource-pack.zip`.
3. Keep textures in the resource pack's `assets/<namespace>/textures/` folders. No per-texture config entries are needed.
4. Restart the server.

The PNG filename becomes the marker automatically: `assets/minecraft/textures/item/thing.png` is matched by `:thing:`. This works for nested texture folders and any namespace. If different paths contain the same PNG filename, item textures are preferred, then block textures, then other paths; the selected path is logged.

Put the marker in the front text of a sign, or in the custom display name of the item placed in an item frame. While a player looks directly at that sign or frame, the matching texture appears in front of it. Each non-transparent PNG pixel is rendered with an RGB color; textures are reduced to at most `max-texture-size` pixels on their longest edge to limit entity count.

The repository includes a small test pack ZIP with `thing.png`. The server must have its resource-pack ZIP locally; the plugin cannot read a pack installed only on a player's client. To keep the texture faithful, use a small pixel-art texture (typically 16x16); Minecraft text glyph rendering and alpha thresholding mean this is a pixel-display approximation, not the original item model renderer.

## Local test server

The prepared Paper 26.3 test server is bound to `127.0.0.1:25565`, with the plugin and `thing-test-pack.zip` already installed. Join with Minecraft 26.3 at `localhost` while the server is running. To start it again from PowerShell, run `start-test-server.ps1` from the project directory; Java 25 or newer is required. Stop the server by entering `stop` in its console.

Write `:thing:` on the front of a sign, or rename an item to `:thing:` and put it in an item frame. Look directly at the sign or frame to see the pixel rendering. The editable pack source is in `test-resource-pack`, and the ready-to-use ZIP is `thing-test-pack.zip`.
