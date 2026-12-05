package it.tuoserver.utensilirp;

import net.md_5.bungee.api.ChatMessageType;
import net.md_5.bungee.api.chat.TextComponent;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.Tag;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.Bisected;
import org.bukkit.block.data.BlockData;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockDamageAbortEvent;
import org.bukkit.event.block.BlockDamageEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scheduler.BukkitTask;

import java.util.*;

public class UtensiliRP extends JavaPlugin implements Listener, CommandExecutor {

    private final String GUI_TITLE = ChatColor.DARK_RED + "" + ChatColor.BOLD + "Utensili Roleplay";
    private final Map<UUID, BukkitTask> activeTasks = new HashMap<>();
    private final Map<UUID, BukkitTask> axeMiningTasks = new HashMap<>();
    private final Map<Location, BlockData> blocksToRestore = new HashMap<>();

    @Override
    public void onEnable() {
        getCommand("utensili").setExecutor(this);
        getServer().getPluginManager().registerEvents(this, this);
        getLogger().info("Plugin UtensiliRP abilitato con successo!");
    }

    @Override
    public void onDisable() {
        for (Map.Entry<Location, BlockData> entry : blocksToRestore.entrySet()) {
            entry.getKey().getBlock().setBlockData(entry.getValue(), false);
        }
        blocksToRestore.clear();
    }

    // --- CREAZIONE OGGETTI ---
    private ItemStack createTool(Material material, int cmd, String name, String... lore) {
        ItemStack item = new ItemStack(material);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(ChatColor.translateAlternateColorCodes('&', name));
            meta.setCustomModelData(cmd);
            List<String> loreList = new ArrayList<>();
            for (String line : lore) {
                loreList.add(ChatColor.translateAlternateColorCodes('&', line));
            }
            meta.setLore(loreList);
            item.setItemMeta(meta);
        }
        return item;
    }

    private ItemStack getAsciaVDF() {
        return createTool(Material.IRON_AXE, 1, "&c&lAscia Vigili del Fuoco",
                "&7Tieni premuto &fTasto Sinistro &7su",
                "&7porte, botole e cancelletti in legno per sfondarli.");
    }

    private ItemStack getPiedeDiPorco() {
        return createTool(Material.STICK, 65, "&6&lPiede di Porco",
                "&7Clicca &fTasto Destro &7su porte in ferro",
                "&7o sbarre in ferro per forzarle (6s).");
    }

    private ItemStack getAriete() {
        return createTool(Material.STICK, 66, "&4&lAriete",
                "&7Clicca &fTasto Destro &7per sfondare",
                "&7porte in legno, ferro e cancelletti.");
    }

    private boolean isCustomTool(ItemStack item, Material mat, int cmd) {
        if (item == null || item.getType() != mat || !item.hasItemMeta()) return false;
        ItemMeta meta = item.getItemMeta();
        return meta.hasCustomModelData() && meta.getCustomModelData() == cmd;
    }

    // --- BARRA DI CARICAMENTO IDENTICA ALLO SCREEN (ACTIONBAR) ---
    private void sendProgressBar(Player player, double progress) {
        int totalBars = 25;
        int completedBars = (int) Math.round(progress * totalBars);
        if (completedBars > totalBars) completedBars = totalBars;
        if (completedBars < 0) completedBars = 0;

        StringBuilder bar = new StringBuilder();
        bar.append(ChatColor.GREEN);
        for (int i = 0; i < completedBars; i++) {
            bar.append("-");
        }
        bar.append(ChatColor.DARK_GRAY);
        for (int i = completedBars; i < totalBars; i++) {
            bar.append("-");
        }

        player.spigot().sendMessage(ChatMessageType.ACTION_BAR, new TextComponent(bar.toString()));
    }

    private void clearActionBar(Player player) {
        player.spigot().sendMessage(ChatMessageType.ACTION_BAR, new TextComponent(""));
    }

    // --- COMANDO /UTENSILI E GUI ---
    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage("Solo i giocatori possono usare questo comando.");
            return true;
        }
        Inventory gui = Bukkit.createInventory(null, 27, GUI_TITLE);
        gui.setItem(11, getAsciaVDF());
        gui.setItem(13, getPiedeDiPorco());
        gui.setItem(15, getAriete());

        player.openInventory(gui);
        return true;
    }

    @EventHandler
    public void onInventoryClick(InventoryClickEvent e) {
        if (!e.getView().getTitle().equals(GUI_TITLE)) return;
        e.setCancelled(true);
        if (e.getCurrentItem() == null || e.getCurrentItem().getType() == Material.AIR) return;

        Player player = (Player) e.getWhoClicked();
        player.getInventory().addItem(e.getCurrentItem().clone());
        player.playSound(player.getLocation(), Sound.ENTITY_ITEM_PICKUP, 1f, 1f);
    }

    // --- LOGICA ASCIA VIGILI DEL FUOCO (TASTO SINISTRO CONTINUO) ---
    @EventHandler
    public void onBlockDamage(BlockDamageEvent e) {
        Player player = e.getPlayer();
        ItemStack item = player.getInventory().getItemInMainHand();
        Block block = e.getBlock();

        if (!isCustomTool(item, Material.IRON_AXE, 1)) return;
        if (!isWoodenBreakable(block.getType())) return;

        cancelAxeTask(player.getUniqueId());

        BukkitTask task = new BukkitRunnable() {
            int ticks = 0;
            final int maxTicks = 50;

            @Override
            public void run() {
                if (!player.isOnline() || !isCustomTool(player.getInventory().getItemInMainHand(), Material.IRON_AXE, 1)) {
                    cancel();
                    return;
                }

                Block target = player.getTargetBlockExact(5);
                if (target == null || !target.getLocation().equals(block.getLocation())) {
                    cancel();
                    return;
                }

                ticks += 5;
                block.getWorld().playSound(block.getLocation(), Sound.BLOCK_WOOD_HIT, 1f, 0.8f);

                if (ticks >= maxTicks) {
                    breakAndScheduleRestore(block);
                    executeAzione(player, player.getName() + " ha sfondato una porta");
                    axeMiningTasks.remove(player.getUniqueId());
                    cancel();
                }
            }
        }.runTaskTimer(this, 0L, 5L);

        axeMiningTasks.put(player.getUniqueId(), task);
    }

    @EventHandler
    public void onBlockDamageAbort(BlockDamageAbortEvent e) {
        cancelAxeTask(e.getPlayer().getUniqueId());
    }

    @EventHandler
    public void onBlockBreak(BlockBreakEvent e) {
        Player player = e.getPlayer();
        ItemStack item = player.getInventory().getItemInMainHand();
        Block block = e.getBlock();

        if (isCustomTool(item, Material.IRON_AXE, 1) && isWoodenBreakable(block.getType())) {
            e.setCancelled(true);
            cancelAxeTask(player.getUniqueId());
            breakAndScheduleRestore(block);
            executeAzione(player, player.getName() + " ha sfondato una porta");
        }
    }

    private void cancelAxeTask(UUID uuid) {
        if (axeMiningTasks.containsKey(uuid)) {
            axeMiningTasks.get(uuid).cancel();
            axeMiningTasks.remove(uuid);
        }
    }

    // --- LOGICA PIEDE DI PORCO E ARIETE (TASTO DESTRO CON BARRA) ---
    @EventHandler
    public void onPlayerInteract(PlayerInteractEvent e) {
        if (e.getHand() != EquipmentSlot.HAND) return;
        if (e.getAction() != Action.RIGHT_CLICK_BLOCK) return;

        Block block = e.getClickedBlock();
        if (block == null) return;

        Player player = e.getPlayer();
        ItemStack item = player.getInventory().getItemInMainHand();
        Material type = block.getType();

        // 1. PIEDE DI PORCO (CMD 65) -> Porte in ferro e Sbarre in ferro (6 secondi = 120 tick)
        if (isCustomTool(item, Material.STICK, 65)) {
            e.setCancelled(true);

            boolean isIronDoor = (type == Material.IRON_DOOR);
            boolean isIronBars = (type == Material.IRON_BARS);

            if (!isIronDoor && !isIronBars) return;

            if (activeTasks.containsKey(player.getUniqueId())) return;

            if (isIronDoor) {
                executeAzione(player, "Una porta sta venendo sfondata");
            } else {
                executeAzione(player, "Una sbarra sta venendo sfondata");
            }

            Location startLoc = player.getLocation();
            final int totalTicks = 120;

            sendProgressBar(player, 0.0);

            BukkitTask task = new BukkitRunnable() {
                int currentTicks = 0;

                @Override
                public void run() {
                    if (!player.isOnline()
                            || !isCustomTool(player.getInventory().getItemInMainHand(), Material.STICK, 65)
                            || player.getLocation().distance(startLoc) > 2.5) {
                        clearActionBar(player);
                        activeTasks.remove(player.getUniqueId());
                        cancel();
                        return;
                    }

                    currentTicks += 2;
                    double progress = (double) currentTicks / totalTicks;
                    sendProgressBar(player, progress);

                    if (currentTicks % 20 == 0) {
                        block.getWorld().playSound(block.getLocation(), Sound.BLOCK_IRON_DOOR_CLOSE, 0.8f, 1.5f);
                    }

                    if (currentTicks >= totalTicks) {
                        sendProgressBar(player, 1.0);
                        breakAndScheduleRestore(block);
                        if (isIronDoor) {
                            executeAzione(player, player.getName() + " ha sfondato una porta");
                        } else {
                            executeAzione(player, "Una sbarra e stata sfondata da " + player.getName());
                        }
                        activeTasks.remove(player.getUniqueId());
                        cancel();
                    }
                }
            }.runTaskTimer(this, 2L, 2L);

            activeTasks.put(player.getUniqueId(), task);
        }

        // 2. ARIETE (CMD 66) -> Porte in legno, porte in ferro, botole in legno e fencegate (NO sbarre)
        else if (isCustomTool(item, Material.STICK, 66)) {
            if (type == Material.IRON_BARS) return;

            if (isWoodenBreakable(type) || type == Material.IRON_DOOR) {
                e.setCancelled(true);

                if (activeTasks.containsKey(player.getUniqueId())) return;

                Location startLoc = player.getLocation();
                final int totalTicks = 60;

                sendProgressBar(player, 0.0);

                BukkitTask task = new BukkitRunnable() {
                    int currentTicks = 0;

                    @Override
                    public void run() {
                        if (!player.isOnline()
                                || !isCustomTool(player.getInventory().getItemInMainHand(), Material.STICK, 66)
                                || player.getLocation().distance(startLoc) > 2.5) {
                            clearActionBar(player);
                            activeTasks.remove(player.getUniqueId());
                            cancel();
                            return;
                        }

                        currentTicks += 2;
                        double progress = (double) currentTicks / totalTicks;
                        sendProgressBar(player, progress);

                        if (currentTicks % 20 == 0) {
                            block.getWorld().playSound(block.getLocation(), Sound.ENTITY_ZOMBIE_ATTACK_WOODEN_DOOR, 1.0f, 0.8f);
                        }

                        if (currentTicks >= totalTicks) {
                            sendProgressBar(player, 1.0);
                            if (type != Material.IRON_DOOR) {
                                block.getWorld().playSound(block.getLocation(), Sound.ENTITY_ZOMBIE_BREAK_WOODEN_DOOR, 1.2f, 0.7f);
                            }
                            breakAndScheduleRestore(block);
                            executeAzione(player, player.getName() + " ha sfondato una porta");
                            activeTasks.remove(player.getUniqueId());
                            cancel();
                        }
                    }
                }.runTaskTimer(this, 2L, 2L);

                activeTasks.put(player.getUniqueId(), task);
            }
        }
    }

    // --- UTILITY DI CONTROLLO E RIGENERAZIONE DOPO 5 MINUTI ---
    private boolean isWoodenBreakable(Material mat) {
        return Tag.WOODEN_DOORS.isTagged(mat)
                || Tag.WOODEN_TRAPDOORS.isTagged(mat)
                || Tag.FENCE_GATES.isTagged(mat);
    }

    private void executeAzione(Player player, String text) {
        player.performCommand("azione " + text);
    }

    private void breakAndScheduleRestore(Block block) {
        Material originalType = block.getType();
        if (block.getBlockData() instanceof Bisected bisected) {
            Block otherHalf = (bisected.getHalf() == Bisected.Half.BOTTOM)
                    ? block.getRelative(BlockFace.UP)
                    : block.getRelative(BlockFace.DOWN);

            saveAndRemoveSingleBlock(block, true);
            if (otherHalf.getType() == originalType || otherHalf.getBlockData() instanceof Bisected) {
                saveAndRemoveSingleBlock(otherHalf, false);
            }
        } else {
            saveAndRemoveSingleBlock(block, true);
        }
    }

    private void saveAndRemoveSingleBlock(Block block, boolean playSound) {
        Location loc = block.getLocation();
        if (blocksToRestore.containsKey(loc)) return;

        Material type = block.getType();
        BlockData savedData = block.getBlockData().clone();
        blocksToRestore.put(loc, savedData);

        if (playSound) {
            if (type == Material.IRON_DOOR) {
                block.getWorld().playSound(loc, Sound.BLOCK_IRON_DOOR_OPEN, 1f, 1f);
            } else {
                block.getWorld().playSound(loc, Sound.ENTITY_ZOMBIE_ATTACK_IRON_DOOR, 1f, 0.9f);
            }
        }

        block.setType(Material.AIR, false);

        new BukkitRunnable() {
            @Override
            public void run() {
                if (blocksToRestore.containsKey(loc)) {
                    loc.getBlock().setBlockData(blocksToRestore.remove(loc), false);
                }
            }
        }.runTaskLater(this, 6000L);
    }
}
