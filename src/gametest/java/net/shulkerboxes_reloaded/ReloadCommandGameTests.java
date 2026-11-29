package net.shulkerboxes_reloaded;

import com.mojang.authlib.GameProfile;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.commands.CommandSource;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.ParseContext;
import net.minecraft.commands.SuggestionBox;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.LevelBasedPermissionSet;
import net.minecraft.server.permissions.PermissionSet;

public class ReloadCommandGameTests {
    @GameTest
    public void reloadPermissionsFeedbackAndFailureRetention(GameTestHelper h) throws Exception {
        var path = FabricLoader.getInstance().getConfigDir().resolve(ShulkerboxesReloaded.ID + ".properties");
        byte[] originalFile = Files.exists(path) ? Files.readAllBytes(path) : null;
        boolean originalSetting = ShulkerboxesReloaded.sneakPlace;
        List<String> feedback = new ArrayList<>();
        CommandSource capture = new CommandSource() {
            @Override public void sendSystemMessage(Component message) { feedback.add(message.getString()); }
            @Override public boolean acceptsSuccess() { return true; }
            @Override public boolean acceptsFailure() { return true; }
            @Override public boolean shouldInformAdmins() { return false; }
        };
        var source = h.getLevel().getServer().createCommandSourceStack().withSource(capture)
                .withPermission(PermissionSet.ALL_PERMISSIONS);
        var gamemaster = source.withPermission(LevelBasedPermissionSet.GAMEMASTER);
        String command = "shulkerboxes_reloaded reload";
        try {
            Files.writeString(path, "sneak_place=false\n");
            h.assertTrue(run(command, gamemaster) == 1 && !ShulkerboxesReloaded.sneakPlace,
                    "Operator level 2 can reload and apply false");
            h.assertTrue(feedback.getLast().equals("[Shulkerboxes Reloaded] Config reloaded. sneak_place=false"),
                    "Success feedback includes prefix and effective setting");

            Files.writeString(path, "sneak_place=true\n");
            for (var permissions : List.of(LevelBasedPermissionSet.ALL, LevelBasedPermissionSet.MODERATOR)) {
                try {
                    run(command, source.withPermission(permissions));
                    h.fail("Reload must reject " + permissions.level());
                } catch (CommandSyntaxException expected) {
                    h.assertFalse(ShulkerboxesReloaded.sneakPlace, "Denied reload must leave the active setting intact");
                }
            }
            h.assertTrue(run(command, source) == 1 && ShulkerboxesReloaded.sneakPlace,
                    "Console can reload the other setting");

            Files.writeString(path, "sneak_place=false\n");
            run(command, source);
            for (String invalid : List.of("sneak_place=invalid\n", "sneak_place=\\uXXXX\n")) {
                Files.writeString(path, invalid);
                h.assertTrue(run(command, source) == 0 && !ShulkerboxesReloaded.sneakPlace,
                        "Invalid reload retains the prior non-default setting");
                h.assertTrue(Files.readString(path).equals(invalid), "Failed reload must not rewrite the file");
                h.assertTrue(feedback.getLast().startsWith("[Shulkerboxes Reloaded] Config reload failed."),
                        "Failure feedback uses the requested prefix");
            }
            Files.delete(path);
            h.assertTrue(run(command, source) == 0 && !ShulkerboxesReloaded.sneakPlace,
                    "Missing config retains active setting rather than silently resetting it");
            h.assertFalse(Files.exists(path), "Reload must not silently recreate a missing config");
            h.assertTrue(feedback.stream().allMatch(message -> message.startsWith("[Shulkerboxes Reloaded]")),
                    "All command feedback is prefixed");
        } finally {
            ShulkerboxesReloaded.sneakPlace = originalSetting;
            if (originalFile == null) Files.deleteIfExists(path);
            else Files.write(path, originalFile);
        }
        h.succeed();
    }

    @GameTest
    public void reloadCommandPacketRespectsGamemasterPermission(GameTestHelper h) {
        h.assertTrue(packetHasReload(h, LevelBasedPermissionSet.GAMEMASTER),
                "Operator level 2 receives the reload command");
        h.assertFalse(packetHasReload(h, LevelBasedPermissionSet.MODERATOR),
                "Operator level 1 does not receive the reload command");
        h.assertFalse(packetHasReload(h, LevelBasedPermissionSet.ALL),
                "Non-operators do not receive the reload command");
        h.succeed();
    }

    private static int run(String command, CommandSourceStack source) throws CommandSyntaxException {
        var parsed = source.getServer().getCommands().parseBox().parse(command, ParseContext.of(source));
        parsed.unpack();
        int[] result = {-1};
        Commands.performCommand(source.withCallback((success, value) -> result[0] = value), parsed, command);
        return result[0];
    }

    private static boolean packetHasReload(GameTestHelper h, LevelBasedPermissionSet permissions) {
        var level = h.getLevel();
        var player = new ServerPlayer(level.getServer(), level, new GameProfile(UUID.randomUUID(), "ReloadProbe"),
                ClientInformation.createDefault()) {
            @Override public PermissionSet permissions() { return permissions; }
        };
        var packet = level.getServer().getCommands().suggestionBox().toPacket(player);
        var roots = SuggestionBox.fromPacket(packet).dumpReport().getAsJsonObject().getAsJsonObject("children");
        var root = roots.getAsJsonObject(ShulkerboxesReloaded.ID);
        return root != null && root.has("children") && root.getAsJsonObject("children").has("reload");
    }
}
