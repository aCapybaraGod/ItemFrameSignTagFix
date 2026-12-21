package dev.itemframetagfix;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.Sign;
import org.bukkit.block.sign.Side;
import org.bukkit.block.data.Directional;
import org.bukkit.block.data.Rotatable;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ItemFrame;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

public final class ItemFrameTagFix extends JavaPlugin implements Listener {
    private static final PlainTextComponentSerializer PLAIN_TEXT = PlainTextComponentSerializer.plainText();
    private static final Vector WORLD_UP = new Vector(0, 1, 0);

    private final Map<String, Texture> textures = new HashMap<>();
    private final Map<UUID, RenderSession> sessions = new HashMap<>();
    private List<String> markers = List.of();
    private double renderDistance;
    private double pixelSpacing;
    private int maxTextureSize;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        renderDistance = Math.max(1.0, getConfig().getDouble("render-distance", 6.0));
        pixelSpacing = Math.max(0.01, getConfig().getDouble("pixel-spacing", 0.035));
        maxTextureSize = Math.max(1, getConfig().getInt("max-texture-size", 32));
        loadTextures();
        Bukkit.getPluginManager().registerEvents(this, this);
        Bukkit.getScheduler().runTaskTimer(this, this::updatePlayers, 1L, 2L);
    }

    @Override
    public void onDisable() {
        for (RenderSession session : sessions.values()) {
            removeDisplays(session.displays);
        }
        sessions.clear();
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        clearSession(event.getPlayer().getUniqueId());
    }

    @EventHandler
    public void onWorldChange(PlayerChangedWorldEvent event) {
        clearSession(event.getPlayer().getUniqueId());
    }

    private void loadTextures() {
        String packName = getConfig().getString("resource-pack", "resource-pack.zip");
        File packFile = new File(getDataFolder(), packName);
        if (!packFile.isFile()) {
            getLogger().warning("Resource pack ZIP not found: " + packFile.getPath());
            return;
        }

        try (ZipFile zip = new ZipFile(packFile)) {
            List<? extends ZipEntry> entries = zip.stream()
                    .filter(entry -> !entry.isDirectory() && textureMarker(entry.getName()) != null)
                    .sorted(Comparator.comparingInt((ZipEntry entry) -> texturePriority(entry.getName()))
                            .thenComparing(entry -> entry.getName().toLowerCase(Locale.ROOT))
                            .thenComparing(ZipEntry::getName))
                    .toList();

            for (ZipEntry entry : entries) {
                String marker = textureMarker(entry.getName());
                if (textures.containsKey(marker)) {
                    getLogger().warning("Duplicate texture filename for " + marker + "; keeping the preferred path and skipping " + entry.getName());
                    continue;
                }
                try (var input = zip.getInputStream(entry)) {
                    BufferedImage image = ImageIO.read(input);
                    if (image == null) {
                        getLogger().warning("Could not read PNG texture: " + entry.getName());
                        continue;
                    }
                    textures.put(marker, Texture.from(image, maxTextureSize));
                } catch (IOException exception) {
                    getLogger().warning("Could not load PNG texture " + entry.getName() + ": " + exception.getMessage());
                }
            }
        } catch (IOException exception) {
            getLogger().severe("Could not load resource pack textures: " + exception.getMessage());
        }

        markers = textures.keySet().stream()
                .sorted(Comparator.comparingInt(String::length).reversed())
                .toList();
        getLogger().info("Loaded " + textures.size() + " texture(s) by PNG filename.");
    }

    private String textureMarker(String entryName) {
        String[] parts = entryName.replace('\\', '/').split("/");
        for (int index = 0; index + 3 < parts.length; index++) {
            if (parts[index].equalsIgnoreCase("assets") && parts[index + 2].equalsIgnoreCase("textures")) {
                String fileName = parts[parts.length - 1];
                if (fileName.toLowerCase(Locale.ROOT).endsWith(".png")) {
                    String baseName = fileName.substring(0, fileName.length() - 4);
                    if (!baseName.isBlank() && !baseName.contains(":")) {
                        return ":" + baseName.toLowerCase(Locale.ROOT) + ":";
                    }
                }
                return null;
            }
        }
        return null;
    }

    private int texturePriority(String entryName) {
        String normalized = entryName.replace('\\', '/').toLowerCase(Locale.ROOT);
        if (normalized.contains("/textures/item/")) {
            return 0;
        }
        if (normalized.contains("/textures/block/")) {
            return 1;
        }
        return 2;
    }

    private void updatePlayers() {
        for (Player player : Bukkit.getOnlinePlayers()) {
            Target target = findTarget(player);
            if (target == null) {
                clearSession(player.getUniqueId());
                continue;
            }

            Texture texture = textures.get(target.marker);
            RenderSession session = sessions.get(player.getUniqueId());
            if (session == null || !session.targetId.equals(target.id)) {
                clearSession(player.getUniqueId());
                session = new RenderSession(target.id, createDisplays(player, texture));
                sessions.put(player.getUniqueId(), session);
            }
            positionDisplays(session.displays, texture, target.anchor, target.surfaceNormal);
        }
    }

    private Target findTarget(Player player) {
        Location eye = player.getEyeLocation();
        Vector direction = eye.getDirection();
        RayTraceResult entityHit = player.getWorld().rayTraceEntities(
                eye, direction, renderDistance, 0.25, entity -> entity instanceof ItemFrame);
        RayTraceResult blockHit = player.getWorld().rayTraceBlocks(eye, direction, renderDistance);

        double entityDistance = entityHit == null ? Double.MAX_VALUE : eye.distance(entityHit.getHitPosition().toLocation(player.getWorld()));
        double blockDistance = blockHit == null ? Double.MAX_VALUE : eye.distance(blockHit.getHitPosition().toLocation(player.getWorld()));

        if (entityHit != null && entityDistance <= blockDistance) {
            Entity hitEntity = entityHit.getHitEntity();
            if (hitEntity instanceof ItemFrame itemFrame) {
                String marker = findMarker(itemName(itemFrame));
                if (marker != null) {
                    return new Target("frame:" + itemFrame.getUniqueId() + ":" + marker, marker,
                            itemFrame.getLocation().add(0, 0.35, 0), itemFrame.getFacing().getDirection());
                }
            }
            return null;
        }

        if (blockHit != null) {
            Block block = blockHit.getHitBlock();
            if (block != null && block.getState() instanceof Sign sign) {
                String marker = findMarker(String.join(" ", sign.getSide(Side.FRONT).getLines()));
                if (marker != null) {
                    return new Target("sign:" + block.getWorld().getUID() + ":" + block.getX() + ":" + block.getY() + ":" + block.getZ() + ":" + marker,
                            marker, block.getLocation().add(0.5, 0.65, 0.5), signNormal(sign));
                }
            }
        }
        return null;
    }

    private String itemName(ItemFrame frame) {
        ItemMeta meta = frame.getItem().getItemMeta();
        if (meta == null) {
            return "";
        }
        Component displayName = meta.displayName();
        return displayName == null ? "" : PLAIN_TEXT.serialize(displayName);
    }

    private Vector signNormal(Sign sign) {
        var data = sign.getBlockData();
        BlockFace facing = data instanceof Directional directional ? directional.getFacing()
                : data instanceof Rotatable rotatable ? rotatable.getRotation() : BlockFace.SOUTH;
        Vector normal = facing.getDirection().setY(0);
        if (normal.lengthSquared() < 0.001) {
            return new Vector(0, 0, 1);
        }
        return normal.normalize();
    }

    private String findMarker(String text) {
        String normalizedText = text.toLowerCase(Locale.ROOT);
        for (String marker : markers) {
            if (normalizedText.contains(marker)) {
                return marker;
            }
        }
        return null;
    }

    private List<TextDisplay> createDisplays(Player viewer, Texture texture) {
        List<TextDisplay> displays = new ArrayList<>(texture.pixels.size());
        World world = viewer.getWorld();
        for (Pixel pixel : texture.pixels) {
            TextDisplay display = world.spawn(viewer.getLocation(), TextDisplay.class, entity -> {
                entity.text(Component.text("█", net.kyori.adventure.text.format.TextColor.color(pixel.rgb)));
                entity.setBillboard(Display.Billboard.FIXED);
                entity.setAlignment(TextDisplay.TextAlignment.CENTER);
                entity.setBackgroundColor(Color.fromARGB(0, 0, 0, 0));
                entity.setDefaultBackground(false);
                entity.setShadowed(false);
                entity.setSeeThrough(true);
                entity.setPersistent(false);
                entity.setInvulnerable(true);
                entity.setVisibleByDefault(false);
                entity.setTransformation(new Transformation(new Vector3f(), new AxisAngle4f(),
                        new Vector3f(0.3f), new AxisAngle4f()));
            });
            viewer.showEntity(this, display);
            displays.add(display);
        }
        return displays;
    }

    private void positionDisplays(List<TextDisplay> displays, Texture texture, Location anchor, Vector surfaceNormal) {
        Vector normal = surfaceNormal.clone().normalize();
        Vector up = Math.abs(normal.getY()) > 0.999 ? new Vector(0, 0, 1) : WORLD_UP.clone();
        Vector right = up.clone().crossProduct(normal).normalize();
        if (right.lengthSquared() < 0.001) {
            right = new Vector(1, 0, 0);
        }
        Location center = anchor.clone().add(normal.clone().multiply(0.18));
        int displayIndex = 0;
        for (Pixel pixel : texture.pixels) {
            double horizontal = (pixel.x - (texture.width - 1) / 2.0) * pixelSpacing;
            double vertical = ((texture.height - 1) / 2.0 - pixel.y) * pixelSpacing;
            Location position = center.clone().add(right.clone().multiply(horizontal)).add(up.clone().multiply(vertical));
            position.setDirection(normal);
            displays.get(displayIndex++).teleport(position);
        }
    }

    private void clearSession(UUID playerId) {
        RenderSession session = sessions.remove(playerId);
        if (session != null) {
            removeDisplays(session.displays);
        }
    }

    private void removeDisplays(List<TextDisplay> displays) {
        for (TextDisplay display : displays) {
            if (display.isValid()) {
                display.remove();
            }
        }
    }

    private record Target(String id, String marker, Location anchor, Vector surfaceNormal) {
    }

    private record RenderSession(String targetId, List<TextDisplay> displays) {
    }

    private record Pixel(int x, int y, int rgb) {
    }

    private record Texture(int width, int height, List<Pixel> pixels) {
        private static Texture from(BufferedImage source, int maxSize) {
            double scale = Math.min(1.0, (double) maxSize / Math.max(source.getWidth(), source.getHeight()));
            int width = Math.max(1, (int) Math.round(source.getWidth() * scale));
            int height = Math.max(1, (int) Math.round(source.getHeight() * scale));
            List<Pixel> pixels = new ArrayList<>();
            for (int y = 0; y < height; y++) {
                for (int x = 0; x < width; x++) {
                    int sourceX = Math.min(source.getWidth() - 1, (int) (x / scale));
                    int sourceY = Math.min(source.getHeight() - 1, (int) (y / scale));
                    int argb = source.getRGB(sourceX, sourceY);
                    if ((argb >>> 24) >= 128) {
                        pixels.add(new Pixel(x, y, argb & 0x00FFFFFF));
                    }
                }
            }
            return new Texture(width, height, List.copyOf(pixels));
        }
    }
}