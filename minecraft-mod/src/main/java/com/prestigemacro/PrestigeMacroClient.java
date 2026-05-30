package com.prestigemacro;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.ingame.HandledScreen;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.LoreComponent;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.screen.ScreenHandler;
import net.minecraft.screen.slot.Slot;
import net.minecraft.screen.slot.SlotActionType;
import net.minecraft.text.Text;
import org.lwjgl.glfw.GLFW;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class PrestigeMacroClient implements ClientModInitializer {

    // -----------------------------------------------------------------------
    // Keybind
    // -----------------------------------------------------------------------
    private static KeyBinding prestigeKey;

    // -----------------------------------------------------------------------
    // State machine
    // -----------------------------------------------------------------------
    private static final int STATE_IDLE         = 0; // doing nothing
    private static final int STATE_COMMAND_SENT = 1; // sent /prestige, waiting
    private static final int STATE_WAITING_GUI  = 2; // waiting for GUI to open
    private static final int STATE_AUTO_MODE    = 3; // watching chat for next level-up

    private static int state          = STATE_IDLE;
    private static int tickDelay      = 0;
    private static int timeoutCounter = 0;

    // Ticks to wait after /prestige before looking for the GUI (0.25 s default).
    // Raise this if the GUI opens slowly on your server.
    private static final int COMMAND_DELAY_TICKS = 5;

    // If GUI never appears within this many ticks, give up and fall back to auto mode.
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
     * Matches "level 50", "Level: 50", "lvl 50", etc. inside nether-star lore.
     * This covers the most common server plugin formats.
     * If your server uses a different format, adjust this pattern.
     */
    private static final Pattern LORE_LEVEL_PATTERN =
            Pattern.compile("(?i)(?:level|lvl)[\\s:]*([0-9]+)");

    /** Fallback: grab the first number in a lore line. */
    private static final Pattern NUMBER_PATTERN =
            Pattern.compile("([0-9]+)");

    /**
     * Matches level-up chat messages such as:
     *   "You leveled up to level 50!"
     *   "You are now level 50"
     *   "Level Up! You reached level 50"
     *   "[Level] 50"
     *
     * If your server uses a different format, adjust this pattern.
     */
    private static final Pattern CHAT_LEVEL_PATTERN =
            Pattern.compile("(?i)(?:level(?:ed)?(?:\\s+up)?|lvl)[\\s:!\\]]*([0-9]+)");

    // -----------------------------------------------------------------------
    // Initialisation
    // -----------------------------------------------------------------------
    @Override
    public void onInitializeClient() {
        prestigeKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.prestige_macro.prestige",
                InputUtil.Type.KEYSYM,
                GLFW.GLFW_KEY_P,
                "key.categories.prestige_macro"
        ));

        ClientTickEvents.END_CLIENT_TICK.register(this::onClientTick);
        ClientReceiveMessageEvents.GAME.register(this::onChatMessage);
    }

    // -----------------------------------------------------------------------
    // Chat listener — fires on every incoming game message
    // -----------------------------------------------------------------------
    private void onChatMessage(Text message, boolean overlay) {
        if (overlay) return; // ignore action bar text

        // Only act in auto mode with a known required level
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
                MinecraftClient client = MinecraftClient.getInstance();
                if (client.player != null) {
                    sendLocalMessage(client,
                            "§a[Prestige Macro] §eLevel §b" + level
                                    + "§e reached — auto-prestiging now!");
                    triggerPrestige(client);
                }
                return;
            }
        }
    }

    // -----------------------------------------------------------------------
    // Tick listener
    // -----------------------------------------------------------------------
    private void onClientTick(MinecraftClient client) {

        // Handle keybind
        if (prestigeKey.wasPressed()) {
            if (state == STATE_AUTO_MODE) {
                // Second press → cancel auto mode
                state = STATE_IDLE;
                requiredLevel = -1;
                sendLocalMessage(client, "§c[Prestige Macro] Auto-prestige disabled.");
                return;
            }
            if (state == STATE_IDLE && client.player != null && client.currentScreen == null) {
                // First press → trigger prestige and enable auto mode
                triggerPrestige(client);
            }
            return;
        }

        // Wait for the server to open the GUI after we sent the command
        if (state == STATE_COMMAND_SENT) {
            if (tickDelay > 0) {
                tickDelay--;
            } else {
                state = STATE_WAITING_GUI;
            }
            return;
        }

        // Poll every tick for the prestige GUI
        if (state == STATE_WAITING_GUI) {
            timeoutCounter++;

            if (timeoutCounter >= TIMEOUT_TICKS) {
                // GUI never opened — still enter auto mode (required level stays as-is)
                sendLocalMessage(client,
                        "§c[Prestige Macro] GUI did not open in time. Auto mode still active.");
                state = STATE_AUTO_MODE;
                return;
            }

            if (client.currentScreen instanceof HandledScreen<?> handledScreen) {
                ScreenHandler handler = handledScreen.getScreenHandler();

                for (Slot slot : handler.slots) {
                    if (!slot.hasStack() || !slot.getStack().isOf(Items.NETHER_STAR)) continue;

                    // ── Read the required level from the nether star lore ──
                    int levelFromLore = readRequiredLevelFromLore(slot.getStack());
                    if (levelFromLore > 0) {
                        requiredLevel = levelFromLore;
                        sendLocalMessage(client,
                                "§a[Prestige Macro] §eNext prestige at level §b"
                                        + requiredLevel + "§e. Watching chat...");
                    } else {
                        sendLocalMessage(client,
                                "§c[Prestige Macro] Could not read required level from lore. "
                                        + "Auto mode active with previous level ("
                                        + requiredLevel + ").");
                    }

                    // ── Click the nether star (left-click) ──
                    client.interactionManager.clickSlot(
                            handler.syncId,
                            slot.id,
                            0,
                            SlotActionType.PICKUP,
                            client.player
                    );

                    // ── Close the GUI ──
                    client.setScreen(null);

                    // ── Enter auto mode, waiting for the next level-up ──
                    state = STATE_AUTO_MODE;
                    return;
                }
                // GUI is open but nether star not found yet — keep waiting
            }
            // No GUI open yet — keep waiting until timeout
        }
    }

    // -----------------------------------------------------------------------
    // Helpers
    // -----------------------------------------------------------------------

    /** Send /prestige and start the GUI-wait sequence. */
    private void triggerPrestige(MinecraftClient client) {
        client.player.networkHandler.sendChatCommand("prestige");
        state = STATE_COMMAND_SENT;
        tickDelay = COMMAND_DELAY_TICKS;
        timeoutCounter = 0;
    }

    /**
     * Reads the nether star's lore component and extracts the required prestige level.
     *
     * Priority:
     *   1. First lore line containing "level"/"lvl" followed by a number.
     *   2. First number found anywhere in the lore (broad fallback).
     *
     * Returns -1 if nothing could be parsed.
     */
    private int readRequiredLevelFromLore(ItemStack stack) {
        LoreComponent lore = stack.get(DataComponentTypes.LORE);
        if (lore == null || lore.lines().isEmpty()) return -1;

        // Pass 1 — look for explicit "level N" phrase
        for (Text line : lore.lines()) {
            String text = line.getString();
            Matcher matcher = LORE_LEVEL_PATTERN.matcher(text);
            if (matcher.find()) {
                try {
                    return Integer.parseInt(matcher.group(1));
                } catch (NumberFormatException ignored) {}
            }
        }

        // Pass 2 — grab first number in any lore line
        for (Text line : lore.lines()) {
            String text = line.getString();
            Matcher matcher = NUMBER_PATTERN.matcher(text);
            if (matcher.find()) {
                try {
                    return Integer.parseInt(matcher.group(1));
                } catch (NumberFormatException ignored) {}
            }
        }

        return -1;
    }

    /** Show a message in the local chat (not sent to the server). */
    private void sendLocalMessage(MinecraftClient client, String message) {
        if (client.player != null) {
            client.player.sendMessage(Text.literal(message), false);
        }
    }
}
