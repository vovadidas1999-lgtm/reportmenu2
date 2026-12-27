package com.example.funcheck;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.time.Duration;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

public class FunCheckPlugin extends JavaPlugin implements Listener {

    private static class ActiveCheck {
        final UUID targetId;
        final String targetName;
        final String moderatorName;
        int secondsLeft;
        BukkitTask task;

        ActiveCheck(UUID targetId, String targetName, String moderatorName, int secondsLeft) {
            this.targetId = targetId;
            this.targetName = targetName;
            this.moderatorName = moderatorName;
            this.secondsLeft = secondsLeft;
        }
    }

    private final Map<UUID, ActiveCheck> activeChecks = new HashMap<>();

    @Override
    public void onEnable() {
        saveDefaultConfig();
        getServer().getPluginManager().registerEvents(this, this);
    }

    @Override
    public void onDisable() {
        for (ActiveCheck check : activeChecks.values()) {
            if (check.task != null) {
                check.task.cancel();
            }
        }
        activeChecks.clear();
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!command.getName().equalsIgnoreCase("check")) {
            return false;
        }

        if (!sender.hasPermission("funcheck.staff")) {
            sender.sendMessage(Component.text("Нет прав на эту команду.", NamedTextColor.RED));
            return true;
        }

        if (args.length == 0) {
            sender.sendMessage(Component.text(
                    "Команды: /check <ник> | /check признан <ник> | /check confirm <ник> | /check ban <ник> [причина]",
                    NamedTextColor.YELLOW
            ));
            return true;
        }

        String first = args[0].toLowerCase();

        if (first.equals("признан")) {
            if (args.length < 2) {
                sender.sendMessage(Component.text("Укажи ник: /check признан <ник>", NamedTextColor.RED));
                return true;
            }
            int days = getConfig().getInt("admit-ban-days", 30);
            String cmdStr = getConfig().getString("admit-ban-command", "ban {player} Признание в читах ({days} дн.)")
                    .replace("{player}", args[1])
                    .replace("{days}", String.valueOf(days));
            cancelCheckByName(args[1]);
            Bukkit.dispatchCommand(Bukkit.getConsoleSender(), cmdStr);
            sender.sendMessage(Component.text("Игрок " + args[1] + " признался и забанен на " + days + " дн.", NamedTextColor.RED));
            return true;
        }

        if (first.equals("confirm")) {
            if (args.length < 2) {
                sender.sendMessage(Component.text("Укажи ник: /check confirm <ник>", NamedTextColor.RED));
                return true;
            }
            ActiveCheck removed = cancelCheckByName(args[1]);
            if (removed == null) {
                sender.sendMessage(Component.text("Игрок " + args[1] + " сейчас не на проверке.", NamedTextColor.RED));
                return true;
            }
            Player target = Bukkit.getPlayer(removed.targetId);
            if (target != null) {
                target.sendMessage(Component.text("Проверка пройдена! Читов не обнаружено.", NamedTextColor.GREEN));
            }
            sender.sendMessage(Component.text("Проверка игрока " + removed.targetName + " подтверждена (читов нет).", NamedTextColor.GREEN));
            return true;
        }

        if (first.equals("ban")) {
            if (args.length < 2) {
                sender.sendMessage(Component.text("Укажи ник: /check ban <ник> [причина]", NamedTextColor.RED));
                return true;
            }
            String targetName = args[1];
            String reason = args.length >= 3
                    ? String.join(" ", Arrays.copyOfRange(args, 2, args.length))
                    : "Нарушение правил при проверке";
            cancelCheckByName(targetName);
            String cmdStr = getConfig().getString("manual-ban-command", "ban {player} {reason}")
                    .replace("{player}", targetName)
                    .replace("{reason}", reason);
            Bukkit.dispatchCommand(Bukkit.getConsoleSender(), cmdStr);
            sender.sendMessage(Component.text("Игрок " + targetName + " забанен. Причина: " + reason, NamedTextColor.RED));
            return true;
        }

        Player target = Bukkit.getPlayerExact(args[0]);
        if (target == null) {
            sender.sendMessage(Component.text("Игрок не найден или оффлайн.", NamedTextColor.RED));
            return true;
        }

        if (activeChecks.containsKey(target.getUniqueId())) {
            sender.sendMessage(Component.text("Этот игрок уже на проверке.", NamedTextColor.RED));
            return true;
        }

        startCheck(target, sender.getName());
        sender.sendMessage(Component.text("Игрок " + target.getName() + " вызван на проверку (5 минут).", NamedTextColor.GREEN));
        return true;
    }

    private void startCheck(Player target, String moderatorName) {
        int seconds = Math.max(1, getConfig().getInt("check-seconds", 300));
        ActiveCheck check = new ActiveCheck(target.getUniqueId(), target.getName(), moderatorName, seconds);

        target.showTitle(Title.title(
                Component.text("ПРОВЕРКА НА ЧИТЫ", NamedTextColor.RED),
                Component.text("У вас 5 минут! Не выходите с сервера.", NamedTextColor.YELLOW),
                Title.Times.times(Duration.ofMillis(200), Duration.ofSeconds(3), Duration.ofMillis(500))
        ));
        target.sendMessage(Component.text("Модератор " + moderatorName + " вызвал вас на проверку. Время: 5 минут.", NamedTextColor.RED));

        check.task = Bukkit.getScheduler().runTaskTimer(this, () -> {
            if (!activeChecks.containsKey(target.getUniqueId())) {
                return;
            }
            if (check.secondsLeft <= 0) {
                activeChecks.remove(target.getUniqueId());
                if (check.task != null) {
                    check.task.cancel();
                }
                int days = getConfig().getInt("timeout-ban-days", 30);
                String cmdStr = getConfig().getString("timeout-ban-command", "ban {player} Не прошёл проверку ({days} дн.)")
                        .replace("{player}", check.targetName)
                        .replace("{days}", String.valueOf(days));
                Bukkit.dispatchCommand(Bukkit.getConsoleSender(), cmdStr);
                return;
            }
            if (check.secondsLeft % 30 == 0 || check.secondsLeft <= 10) {
                target.sendActionBar(Component.text("До конца проверки: " + check.secondsLeft + " сек.", NamedTextColor.GOLD));
            }
            check.secondsLeft--;
        }, 0L, 20L);

        activeChecks.put(target.getUniqueId(), check);
    }

    private ActiveCheck cancelCheckByName(String name) {
        ActiveCheck found = null;
        for (ActiveCheck check : activeChecks.values()) {
            if (check.targetName.equalsIgnoreCase(name)) {
                found = check;
                break;
            }
        }
        if (found != null) {
            if (found.task != null) {
                found.task.cancel();
            }
            activeChecks.remove(found.targetId);
        }
        return found;
    }

    @EventHandler
    public void onMove(PlayerMoveEvent event) {
        if (!activeChecks.containsKey(event.getPlayer().getUniqueId())) {
            return;
        }
        if (!event.getFrom().toVector().equals(event.getTo().toVector())) {
            event.setTo(event.getFrom());
        }
    }

    @EventHandler
    public void onCommandPreprocess(PlayerCommandPreprocessEvent event) {
        if (activeChecks.containsKey(event.getPlayer().getUniqueId())) {
            event.setCancelled(true);
            event.getPlayer().sendMessage(Component.text("Во время проверки нельзя использовать команды!", NamedTextColor.RED));
        }
    }

    @EventHandler
    public void onDamage(EntityDamageEvent event) {
        if (event.getEntity() instanceof Player player && activeChecks.containsKey(player.getUniqueId())) {
            event.setCancelled(true);
            return;
        }
        if (event instanceof EntityDamageByEntityEvent byEntity && byEntity.getDamager() instanceof Player damager) {
            if (activeChecks.containsKey(damager.getUniqueId())) {
                event.setCancelled(true);
            }
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        ActiveCheck check = activeChecks.remove(event.getPlayer().getUniqueId());
        if (check != null) {
            if (check.task != null) {
                check.task.cancel();
            }
            int days = getConfig().getInt("quit-ban-days", 35);
            String cmdStr = getConfig().getString("quit-ban-command", "ban {player} Выход во время проверки ({days} дн.)")
                    .replace("{player}", check.targetName)
                    .replace("{days}", String.valueOf(days));
            Bukkit.dispatchCommand(Bukkit.getConsoleSender(), cmdStr);
        }
    }
}
