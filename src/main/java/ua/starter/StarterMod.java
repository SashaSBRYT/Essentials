package ua.starter;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

public class StarterMod implements ModInitializer {

    private static final long KIT_COOLDOWN_MS = 60L * 60L * 1000L;

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static Path file;
    private static Data data = new Data();

    public static class Home {
        String dim;
        double x, y, z;
        float yaw, pitch;
    }

    public static class Data {
        Map<String, Map<String, Home>> homes = new HashMap<>();
        Map<String, Long> kits = new HashMap<>();
    }

    @Override
    public void onInitialize() {
        file = FabricLoader.getInstance().getConfigDir().resolve("starter-essentials.json");
        load();

        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) -> {

            dispatcher.register(Commands.literal("start")
                    .executes(ctx -> giveKit(ctx.getSource())));

            dispatcher.register(Commands.literal("tpa")
                    .then(Commands.argument("player", EntityArgument.player())
                            .executes(ctx -> {
                                ServerPlayer me = ctx.getSource().getPlayerOrException();
                                ServerPlayer target = EntityArgument.getPlayer(ctx, "player");
                                if (me == target) {
                                    ctx.getSource().sendFailure(Component.literal("Не можна телепортуватися до себе."));
                                    return 0;
                                }
                                teleport(me, (ServerLevel) target.level(),
                                        target.getX(), target.getY(), target.getZ(),
                                        target.getYRot(), target.getXRot());
                                ctx.getSource().sendSuccess(
                                        () -> Component.literal("Телепортовано до " + target.getName().getString()), false);
                                return 1;
                            })));

            dispatcher.register(Commands.literal("sethome")
                    .then(Commands.argument("name", StringArgumentType.word())
                            .executes(ctx -> {
                                ServerPlayer p = ctx.getSource().getPlayerOrException();
                                String name = StringArgumentType.getString(ctx, "name");
                                Home h = new Home();
                                ServerLevel level = (ServerLevel) p.level();
                                h.dim = level.dimension().toString();
                                h.x = p.getX();
                                h.y = p.getY();
                                h.z = p.getZ();
                                h.yaw = p.getYRot();
                                h.pitch = p.getXRot();
                                data.homes.computeIfAbsent(p.getUUID().toString(), k -> new HashMap<>()).put(name, h);
                                save();
                                ctx.getSource().sendSuccess(
                                        () -> Component.literal("Дім «" + name + "» збережено."), false);
                                return 1;
                            })));

            dispatcher.register(Commands.literal("home")
                    .then(Commands.argument("name", StringArgumentType.word())
                            .suggests((ctx, builder) -> {
                                try {
                                    ServerPlayer p = ctx.getSource().getPlayerOrException();
                                    Map<String, Home> m = data.homes.get(p.getUUID().toString());
                                    if (m != null) {
                                        return SharedSuggestionProvider.suggest(m.keySet(), builder);
                                    }
                                } catch (CommandSyntaxException ignored) {
                                }
                                return builder.buildFuture();
                            })
                            .executes(ctx -> {
                                CommandSourceStack src = ctx.getSource();
                                ServerPlayer p = src.getPlayerOrException();
                                String name = StringArgumentType.getString(ctx, "name");
                                Map<String, Home> m = data.homes.get(p.getUUID().toString());
                                Home h = m == null ? null : m.get(name);
                                if (h == null) {
                                    src.sendFailure(Component.literal("Дім «" + name + "» не знайдено."));
                                    return 0;
                                }
                                ServerLevel target = null;
                                for (ServerLevel l : src.getServer().getAllLevels()) {
                                    if (l.dimension().toString().equals(h.dim)) {
                                        target = l;
                                        break;
                                    }
                                }
                                if (target == null) {
                                    src.sendFailure(Component.literal("Світ цього дому недоступний."));
                                    return 0;
                                }
                                teleport(p, target, h.x, h.y, h.z, h.yaw, h.pitch);
                                src.sendSuccess(() -> Component.literal("Телепортовано до дому «" + name + "»"), false);
                                return 1;
                            })));
        });
    }

    private static int giveKit(CommandSourceStack src) throws CommandSyntaxException {
        ServerPlayer p = src.getPlayerOrException();
        String id = p.getUUID().toString();
        long now = System.currentTimeMillis();
        long left = data.kits.getOrDefault(id, 0L) + KIT_COOLDOWN_MS - now;

        if (left > 0) {
            long minutes = (left + 59_999L) / 60_000L;
            src.sendFailure(Component.literal("Набір можна взяти знову через " + minutes + " хв."));
            return 0;
        }

        equip(p, EquipmentSlot.HEAD, Items.IRON_HELMET);
        equip(p, EquipmentSlot.CHEST, Items.IRON_CHESTPLATE);
        equip(p, EquipmentSlot.LEGS, Items.IRON_LEGGINGS);
        equip(p, EquipmentSlot.FEET, Items.IRON_BOOTS);
        give(p, new ItemStack(Items.IRON_SWORD));

        give(p, new ItemStack(Items.DIAMOND_PICKAXE));

        give(p, new ItemStack(Items.HONEY_BOTTLE, 8));
        give(p, new ItemStack(Items.GOLDEN_APPLE, 2));
        give(p, new ItemStack(Items.COOKED_BEEF, 24));

        give(p, new ItemStack(Items.WATER_BUCKET));
        give(p, new ItemStack(Items.BOW));
        give(p, new ItemStack(Items.ARROW, 32));

        data.kits.put(id, now);
        save();
        src.sendSuccess(() -> Component.literal("Ви отримали стартовий набір!"), false);
        return 1;
    }

    private static void equip(ServerPlayer p, EquipmentSlot slot, Item item) {
        ItemStack stack = new ItemStack(item);
        if (p.getItemBySlot(slot).isEmpty()) {
            p.setItemSlot(slot, stack);
        } else {
            give(p, stack);
        }
    }

    private static void give(ServerPlayer p, ItemStack stack) {
        if (!p.getInventory().add(stack) && !stack.isEmpty()) {
            p.drop(stack, false);
        }
    }

    private static void teleport(ServerPlayer p, ServerLevel level,
                                 double x, double y, double z, float yaw, float pitch) {
        p.teleportTo(level, x, y, z, Set.of(), yaw, pitch, true);
    }

    private static void load() {
        try {
            if (Files.exists(file)) {
                Data d = GSON.fromJson(Files.readString(file), Data.class);
                if (d != null) {
                    data = d;
                    if (data.homes == null) data.homes = new HashMap<>();
                    if (data.kits == null) data.kits = new HashMap<>();
                }
            }
        } catch (IOException e) {
            e.printStackTrace();
        }
    }

    private static void save() {
        try {
            Files.writeString(file, GSON.toJson(data));
        } catch (IOException e) {
            e.printStackTrace();
        }
    }
                            }
