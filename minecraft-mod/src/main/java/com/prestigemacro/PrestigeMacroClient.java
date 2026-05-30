package com.prestigemacro;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemLore;
import org.lwjgl.glfw.GLFW;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class PrestigeMacroClient implements ClientModInitializer {

    // -----------------------------------------------------------------------
    // Keybinds
    //   P = one-shot manual prestige (runs once and stops)
    //   O = toggle auto-prestige mode on/off
    // -----------------------------------------------------------------------
    private static KeyMapping manualPrestigeKey;
    private static KeyMapping autoPrestigeKey;

    // -----------------------------------------------------------------------
    // State machine
    // -----------------------------------------------------------------------
    private static final int STATE_IDLE         = 0; // doing nothing
    private static final int STATE_COMMAND_SENT = 1; // /prestige sent, waiting
    private static final int STATE_WAITING_GUI  = 2; // watching for GUI to open
    private static final int STATE_AUTO_MODE    = 3; // watching chat for level-up

    private static int state          = STATE_IDLE;
    private static int tickDelay      = 0;
    private static int timeoutCounter = 0;

    /**
     * Whether the current prestige cycle was started by auto mode.
     * After clicking the nether star:
     *   true  → go back to STATE_AUTO_MODE (keep watching for next level-up)
     *   false → go back to STATE_IDLE      (manual one-shot, done)
     */
    private static boolean isAutoTriggered = false;

    // Ticks to wait after /prestige before polling for the GUI (~0.25 s).
    // Raise this if your server's GUI opens slowly.
    private static final int COMMAND_DELAY_TICKS = 5;

    // Safety timeout: reset if GUI never appears within this many ticks (~5 s).
    private static final int TIMEOUT_TICKS = 100;

    // -----------------------------------------------------------------------
    // Auto-prestige state
    // -----------------------------------------------------------------------
    /** Level the player must reach to prestige next. -1 = not yet known. */
    private static int requiredLevel = -1;

    // -----------------------------------------------------------------------
    // Regex patterns
    // -----------------------------------------------------------------------
    /**
     * Matches "level 50", "Level: 50", "lvl 50", etc. in nether-star lore.
     * Edit this if your server uses different phrasing.
     */
    private static final Pattern LORE_LEVEL_PATTERN =
            Pattern.compile("(?i)(?:level|lvl)[\\s:]*([0-9]+)");

    /** Fallback: first number found anywhere in the lore. */
    private static final Pattern NUMBER_PATTERN =
            Pattern.compile("([0-9]+)");

    /**
     * Matches level-up chat messages such as:
     *   "You leveled up to level 50!"
     *   "You are now level 50"
     *   "Level Up! You reached level 50"
     * Edit this if your server uses a different format.
     */
    private static final Pattern CHAT_LEVEL_PATTERN =
            Pattern.compile("(?i)(?:level(?:ed)?(?:\\s+up)?|lvl)[\\s:!\\]]*([0-9]+)");

    // -----------------------------------------------------------------------
    // Initialisation
    // -----------------------------------------------------------------------
    @Override
    public void onInitializeClient() {
        manualPrestigeKey = KeyBindingHelper.registerKeyBinding(new KeyMapping(
                "key.prestige_macro.prestige",
                InputConstants.Type.KEYSYM,
                GLFW.GLFW_KEY_P,
                "key.categories.prestige_macro"
        ));

        autoPrestigeKey = KeyBindingHelper.registerKeyBinding(new KeyMapping(
                "key.prestige_macro.auto_prestige",
                InputConstants.Type.KEYSYM,
                GLFW.GLFW_KEY_O,
                "key.categories.prestige_macro"
        ));

        ClientTickEvents.END_CLIENT_TICK.register(this::onClientTick);
        ClientReceiveMessageEvents.GAME.register(this::onChatMessage);
    }

    // -----------------------------------------------------------------------
    // Chat listener — fires on every incoming game message
    // -----------------------------------------------------------------------
    private void onChatMessage(Component message, boolean overlay) {
        if (overlay) return; // ignore action bar text
        if (state != STATE_AUTO_MODE || requiredLevel < 0) return;

        String text = message.getString();
        Matcher matcher = CHAT_LEVEL_PATTERN.matcher(text);

        while (matcher.find()) {
            int level;
            try {
                level = Integer.parseInt(matcher.group(1));
            } catch (NumberFormatException e) {
                continue;
            }

            if (level == requiredLevel) {
                Minecraft client = Minecraft.getInstance();
                if (client.player != null) {
                    sendLocalMessage(client,
                            "§a[Auto Prestige] §eLevel §b" + level + "§e reached — auto-prestiging!");
                    isAutoTriggered = true;
                    triggerPrestige(client);
                }
                return;
            }
        }
    }

    // -----------------------------------------------------------------------
    // Tick listener
    // -----------------------------------------------------------------------
    private void onClientTick(Minecraft client) {

        // ── Manual prestige key (P) ──────────────────────────────────────
        if (manualPrestigeKey.consumeClick()) {
            if (state == STATE_IDLE
                    && client.player != null
                    && client.screen == null) {
                isAutoTriggered = false;
                triggerPrestige(client);
                sendLocalMessage(client, "§e[Prestige Macro] Manual prestige triggered.");
            }
        }

        // ── Auto prestige toggle key (O) ──────────────────────────────────
        if (autoPrestigeKey.consumeClick()) {
            if (state == STATE_AUTO_MODE) {
                state = STATE_IDLE;
                requiredLevel = -1;
                isAutoTriggered = false;
                sendLocalMessage(client, "§c[Auto Prestige] Auto-prestige disabled.");
            } else if (state == STATE_IDLE
                    && client.player != null
                    && client.screen == null) {
                isAutoTriggered = true;
                sendLocalMessage(client,
                        "§a[Auto Prestige] Enabled. Triggering initial prestige to read required level...");
                triggerPrestige(client);
            }
        }

        // ── Wait for GUI to open after the command ────────────────────────
        if (state == STATE_COMMAND_SENT) {
            if (tickDelay > 0) {
                tickDelay--;
            } else {
                state = STATE_WAITING_GUI;
            }
            return;
        }

        // ── Poll for the prestige GUI ─────────────────────────────────────
        if (state == STATE_WAITING_GUI) {
            timeoutCounter++;

            if (timeoutCounter >= TIMEOUT_TICKS) {
                sendLocalMessage(client,
                        "§c[Prestige Macro] GUI did not open. "
                                + (isAutoTriggered ? "Still watching for level-up." : ""));
                state = isAutoTriggered ? STATE_AUTO_MODE : STATE_IDLE;
                return;
            }

            if (client.screen instanceof AbstractContainerScreen<?> containerScreen) {
                AbstractContainerMenu menu = containerScreen.getMenu();

                for (Slot slot : menu.slots) {
                    if (!slot.hasItem() || !slot.getItem().is(Items.NETHER_STAR)) continue;

                    // Read required level from lore (only meaningful in auto mode)
                    if (isAutoTriggered) {
                        int levelFromLore = readRequiredLevelFromLore(slot.getItem());
                        if (levelFromLore > 0) {
                            requiredLevel = levelFromLore;
                            sendLocalMessage(client,
                                    "§a[Auto Prestige] §eNext prestige at level §b"
                                            + requiredLevel + "§e. Watching...");
                        } else {
                            sendLocalMessage(client,
                                    "§c[Auto Prestige] Could not read level from lore"
                                            + (requiredLevel > 0
                                            ? " — keeping previous: " + requiredLevel
                                            : "") + ".");
                        }
                    }

                    // Left-click the nether star slot
                    client.gameMode.handleInventoryMouseClick(
                            menu.containerId,
                            slot.index,
                            0,              // mouse button 0 = left click
                            ClickType.PICKUP,
                            client.player
                    );

                    // Close the GUI
                    client.setScreen(null);

                    // Return to appropriate state
                    state = isAutoTriggered ? STATE_AUTO_MODE : STATE_IDLE;
                    return;
                }
                // GUI open but no nether star yet — keep waiting
            }
            // No GUI open yet — keep waiting until timeout
        }
    }

    // -----------------------------------------------------------------------
    // Helpers
    // -----------------------------------------------------------------------

    private void triggerPrestige(Minecraft client) {
        client.player.connection.sendCommand("prestige");
        state = STATE_COMMAND_SENT;
        tickDelay = COMMAND_DELAY_TICKS;
        timeoutCounter = 0;
    }

    /**
     * Reads the nether star's lore and extracts the required prestige level.
     *
     * Priority:
     *   1. First lore line containing "level"/"lvl" + a number.
     *   2. First number found anywhere in the lore (broad fallback).
     *
     * Returns -1 if nothing could be parsed.
     */
    private int readRequiredLevelFromLore(ItemStack stack) {
        ItemLore lore = stack.get(DataComponents.LORE);
        if (lore == null || lore.lines().isEmpty()) return -1;

        // Pass 1 — explicit "level N" phrase
        for (Component line : lore.lines()) {
            Matcher m = LORE_LEVEL_PATTERN.matcher(line.getString());
            if (m.find()) {
                try { return Integer.parseInt(m.group(1)); }
                catch (NumberFormatException ignored) {}
            }
        }

        // Pass 2 — first number in any lore line
        for (Component line : lore.lines()) {
            Matcher m = NUMBER_PATTERN.matcher(line.getString());
            if (m.find()) {
                try { return Integer.parseInt(m.group(1)); }
                catch (NumberFormatException ignored) {}
            }
        }

        return -1;
    }

    /** Show a message in the local chat only (not sent to the server). */
    private void sendLocalMessage(Minecraft client, String message) {
        if (client.player != null) {
            client.player.displayClientMessage(Component.literal(message), false);
        }
    }
}
