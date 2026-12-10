package cn.huiji.intensifyenhancer;

import net.kyori.adventure.text.minimessage.MiniMessage;
import org.black_ixx.playerpoints.PlayerPoints;
import org.black_ixx.playerpoints.PlayerPointsAPI;
import org.bstats.bukkit.Metrics;
import org.bstats.charts.SimplePie;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

public final class IntensifyEnhancer extends JavaPlugin implements Listener, TabCompleter {

    private static final int GUI_SIZE = 27;
    private static final int SLOT_POINTS = 11;
    private static final int SLOT_INPUT = 13;
    private static final int SLOT_EXP = 15;
    private static final int SLOT_FREE = 16;

    private enum PayType {
        POINTS, EXP, FREE
    }

    private final MiniMessage mm = MiniMessage.miniMessage();
    private final Map<UUID, Inventory> openInv = new HashMap<>();

    private PlayerPointsAPI pointsAPI;

    private int moneyCost;
    private int expCost;
    private boolean levelMode;
    private String successMsg, failMsg, noItemMsg, alreadyMsg, noPermMsg;

    @Override
    public void onEnable() {
        if (Bukkit.getPluginManager().getPlugin("PlayerPoints") == null) {
            getLogger().severe("未找到 PlayerPoints！");
            getServer().getPluginManager().disablePlugin(this);
            return;
        }

        pointsAPI = PlayerPoints.getInstance().getAPI();

        saveDefaultConfig();
        loadConfigValue();

        getServer().getPluginManager().registerEvents(this, this);
        Objects.requireNonNull(getCommand("ie")).setTabCompleter(this);

        new Metrics(this, 31013)
                .addCustomChart(new SimplePie("exp_mode", () -> levelMode ? "level" : "points"));

        getLogger().info("强化插件已启用！");
    }

    @Override
    public void onDisable() {
        // 关服 / reload 时把还放在 GUI 里的物品还给玩家，避免丢失
        for (Map.Entry<UUID, Inventory> entry : openInv.entrySet()) {
            Player player = Bukkit.getPlayer(entry.getKey());
            if (player == null) continue;
            ItemStack item = entry.getValue().getItem(SLOT_INPUT);
            if (item != null && !item.getType().isAir()) {
                giveBack(player, item);
            }
        }
        openInv.clear();
    }

    private void loadConfigValue() {
        reloadConfig();

        moneyCost = Math.max(0, getConfig().getInt("money-cost", 10));
        expCost = Math.max(0, getConfig().getInt("exp-cost", 5));

        String mode = getConfig().getString("exp-mode", "points");
        levelMode = "level".equalsIgnoreCase(mode);
        if (!"level".equalsIgnoreCase(mode) && !"points".equalsIgnoreCase(mode)) {
            getLogger().warning("exp-mode 配置无效（" + mode + "），已回退为 points。");
        }

        successMsg = getConfig().getString("success-message", "<green>强化成功！");
        failMsg = getConfig().getString("fail-message", "<red>资源不足！");
        noItemMsg = getConfig().getString("no-item-message", "<red>请手持一个物品！");
        alreadyMsg = getConfig().getString("already-message", "<yellow>该物品已经是无法破坏！");
        noPermMsg = getConfig().getString("no-permission", "<red>你没有权限！");
    }

    private void msg(Player player, String text) {
        player.sendMessage(mm.deserialize(text));
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage("只有玩家能使用！");
            return true;
        }

        if (args.length == 1 && args[0].equalsIgnoreCase("gui")) {
            openGUI(player);
            return true;
        }

        if (args.length == 1 && args[0].equalsIgnoreCase("reload")) {
            if (!player.hasPermission("ie.admin")) {
                msg(player, noPermMsg);
                return true;
            }
            loadConfigValue();
            msg(player, "<yellow>配置已重载！");
            return true;
        }

        // 命令强化：有 ie.un 权限直接免费，无视点券和经验
        if (args.length == 1 && args[0].equalsIgnoreCase("un")) {
            if (!player.hasPermission("ie.un")) {
                msg(player, noPermMsg);
                return true;
            }
            ItemStack item = player.getInventory().getItemInMainHand();
            if (item == null || item.getType().isAir()) {
                msg(player, noItemMsg);
                return true;
            }
            enhance(player, item, PayType.FREE);
            return true;
        }

        msg(player, "<red>用法: /ie gui | /ie un");
        return true;
    }

    /**
     * 统一的强化入口：校验物品 -> 扣费/校验权限 -> 附上无法破坏
     */
    private boolean enhance(Player player, ItemStack target, PayType type) {
        if (target == null || target.getType().isAir()) {
            msg(player, noItemMsg);
            return false;
        }

        ItemMeta meta = target.getItemMeta();
        if (meta == null) return false;

        if (meta.isUnbreakable()) {
            msg(player, alreadyMsg);
            return false;
        }

        switch (type) {
            case FREE -> {
                if (!player.hasPermission("ie.un")) {
                    msg(player, noPermMsg);
                    return false;
                }
            }
            case POINTS -> {
                int points = pointsAPI.look(player.getUniqueId());
                if (points < moneyCost || !pointsAPI.take(player.getUniqueId(), moneyCost)) {
                    msg(player, failMsg);
                    return false;
                }
            }
            case EXP -> {
                if (levelMode) {
                    int level = player.getLevel();
                    if (level < expCost) {
                        msg(player, failMsg);
                        return false;
                    }
                    player.setLevel(level - expCost);
                } else {
                    int total = player.getTotalExperience();
                    if (total < expCost) {
                        msg(player, failMsg);
                        return false;
                    }
                    player.setTotalExperience(total - expCost);
                }
            }
        }

        meta.setUnbreakable(true);
        target.setItemMeta(meta);
        msg(player, successMsg);
        return true;
    }

    private void openGUI(Player player) {
        Inventory inv = Bukkit.createInventory(null, GUI_SIZE, "强化界面");

        for (int i = 0; i < GUI_SIZE; i++) {
            if (i == SLOT_POINTS || i == SLOT_INPUT || i == SLOT_EXP || i == SLOT_FREE) continue;
            inv.setItem(i, createItem(Material.GRAY_STAINED_GLASS_PANE, " ", null));
        }
        inv.setItem(SLOT_INPUT, null);

        // 点券兑换
        int points = pointsAPI.look(player.getUniqueId());
        List<String> moneyLore = Arrays.asList(
                "§7消耗: " + (points >= moneyCost ? "§e" : "§c") + moneyCost + " 点券",
                "§7当前: §a" + points + " 点券",
                "",
                points < moneyCost ? "§c点券不足！" : "§a点击兑换",
                "§7效果: §a无法破坏"
        );
        inv.setItem(SLOT_POINTS, createItem(Material.GOLD_INGOT, "§6点券兑换", moneyLore));

        // 经验兑换
        boolean enoughExp = levelMode
                ? player.getLevel() >= expCost
                : player.getTotalExperience() >= expCost;
        String costText = levelMode ? expCost + " 等级" : expCost + " 经验";
        String currentText = levelMode
                ? player.getLevel() + " 等级"
                : player.getTotalExperience() + " 经验 §8(等级:" + player.getLevel() + ")";
        List<String> expLore = Arrays.asList(
                "§7消耗: " + (enoughExp ? "§e" : "§c") + costText,
                "§7当前: §a" + currentText,
                "",
                enoughExp ? "§a点击兑换" : "§c经验不足！",
                "§7效果: §a无法破坏"
        );
        inv.setItem(SLOT_EXP, createItem(Material.EXPERIENCE_BOTTLE, "§a经验兑换", expLore));

        // ie.un 权限：直接免费附魔
        boolean canFree = player.hasPermission("ie.un");
        List<String> freeLore = Arrays.asList(
                "§7消耗: §a无",
                "§7权限: " + (canFree ? "§aie.un" : "§cie.un"),
                "",
                canFree ? "§a点击直接附魔" : "§c需要 ie.un 权限",
                "§7效果: §a无法破坏"
        );
        inv.setItem(SLOT_FREE, createItem(
                canFree ? Material.NETHER_STAR : Material.BARRIER,
                canFree ? "§b直接附魔" : "§c直接附魔",
                freeLore
        ));

        openInv.put(player.getUniqueId(), inv);
        player.openInventory(inv);
    }

    private ItemStack createItem(Material mat, String name, List<String> lore) {
        ItemStack item = new ItemStack(mat);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(name);
            if (lore != null) meta.setLore(lore);
            item.setItemMeta(meta);
        }
        return item;
    }

    @EventHandler
    public void onClick(InventoryClickEvent e) {
        if (!(e.getWhoClicked() instanceof Player player)) return;

        Inventory inv = openInv.get(player.getUniqueId());
        if (inv == null || !e.getView().getTopInventory().equals(inv)) return;

        // 点的是 GUI 顶层：只允许 13 槽取放，按钮和装饰玻璃不能被拿走
        if (e.getClickedInventory() != null && e.getClickedInventory().equals(inv)) {
            if (e.getSlot() != SLOT_INPUT) {
                e.setCancelled(true);
            }
            return;
        }

        // 点的是玩家背包：普通点击要放行，否则玩家拿不起武器；
        // 但 shift-click 会把物品自动塞进 GUI 其它槽，必须拦掉
        if (e.isShiftClick() || e.getClickedInventory() == null) {
            e.setCancelled(true);
        }
    }

    @EventHandler
    public void onDrag(InventoryDragEvent e) {
        if (!(e.getWhoClicked() instanceof Player player)) return;

        Inventory inv = openInv.get(player.getUniqueId());
        if (inv == null || !e.getView().getTopInventory().equals(inv)) return;

        // 只检查 GUI 顶层的槽位：除 13 槽外不能被拖拽影响。
        // raw slot >= 背包起始位置的是玩家背包槽（拖拽的来源），不要拦，
        // 否则从背包拖武器到 13 槽会被整个取消。
        for (int slot : e.getRawSlots()) {
            if (slot < inv.getSize() && slot != SLOT_INPUT) {
                e.setCancelled(true);
                return;
            }
        }
    }

    @EventHandler
    public void onButtonClick(InventoryClickEvent e) {
        if (!(e.getWhoClicked() instanceof Player player)) return;

        Inventory inv = openInv.get(player.getUniqueId());
        if (inv == null || !e.getView().getTopInventory().equals(inv)) return;
        if (e.getClickedInventory() == null || !e.getClickedInventory().equals(inv)) return;

        PayType type = switch (e.getSlot()) {
            case SLOT_POINTS -> PayType.POINTS;
            case SLOT_EXP -> PayType.EXP;
            case SLOT_FREE -> PayType.FREE;
            default -> null;
        };
        if (type == null) return;

        ItemStack target = inv.getItem(SLOT_INPUT);
        if (target == null || target.getType().isAir()) {
            msg(player, "<red>请先放入武器！");
            return;
        }

        if (enhance(player, target, type)) {
            player.updateInventory();
        }
    }

    @EventHandler
    public void onClose(InventoryCloseEvent e) {
        if (!(e.getPlayer() instanceof Player player)) return;

        Inventory inv = openInv.remove(player.getUniqueId());
        if (inv == null) return;

        ItemStack item = inv.getItem(SLOT_INPUT);
        if (item != null && !item.getType().isAir()) {
            giveBack(player, item);
        }
    }

    private void giveBack(Player player, ItemStack item) {
        HashMap<Integer, ItemStack> left = player.getInventory().addItem(item);
        left.values().forEach(i ->
                player.getWorld().dropItemNaturally(player.getLocation(), i)
        );
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length == 1) {
            List<String> list = new ArrayList<>();
            String prefix = args[0].toLowerCase(Locale.ROOT);
            if ("gui".startsWith(prefix)) list.add("gui");
            if ("reload".startsWith(prefix) && sender.hasPermission("ie.admin")) list.add("reload");
            if ("un".startsWith(prefix) && sender.hasPermission("ie.un")) list.add("un");
            return list;
        }
        return Collections.emptyList();
    }
}
