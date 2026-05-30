package com.prestigemacro;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.ingame.HandledScreen;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import net.minecraft.item.Items;
import net.minecraft.screen.ScreenHandler;
import net.minecraft.screen.slot.Slot;
import net.minecraft.screen.slot.SlotActionType;
import org.lwjgl.glfw.GLFW;

import java.util.List;

public class PrestigeMacroClient implements ClientModInitializer {

    private static KeyBinding prestigeKey;

    // State machine constants
    private static final int STATE_IDLE          = 0;
    private static final int STATE_COMMAND_SENT  = 1;
    private static final int STATE_WAITING_GUI   = 2;

    private static int state     = STATE_IDLE;
    private static int tickDelay = 0;

    // How many ticks to wait after sending the command before checking for the GUI.
    // Increase this number (e.g. to 10) if the GUI opens slowly on your server.
    private static final int COMMAND_DELAY_TICKS = 5;

    // Safety timeout: if the GUI hasn't appeared after this many ticks, reset.
    private static final int TIMEOUT_TICKS = 100;
    private static int timeoutCounter = 0;

    @Override
    public void onInitializeClient() {
        prestigeKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.prestige_macro.prestige",
                InputUtil.Type.KEYSYM,
                GLFW.GLFW_KEY_P,
                "key.categories.prestige_macro"
        ));

        ClientTickEvents.END_CLIENT_TICK.register(this::onClientTick);
    }

    private void onClientTick(MinecraftClient client) {
        // Check for key press only when idle and in-game
        if (state == STATE_IDLE && prestigeKey.wasPressed()) {
            if (client.player != null && client.currentScreen == null) {
                // Send the /prestige command
                client.player.networkHandler.sendChatCommand("prestige");
                state = STATE_COMMAND_SENT;
                tickDelay = COMMAND_DELAY_TICKS;
                timeoutCounter = 0;
            }
            return;
        }

        // Wait a few ticks for the GUI to open after the command
        if (state == STATE_COMMAND_SENT) {
            if (tickDelay > 0) {
                tickDelay--;
            } else {
                state = STATE_WAITING_GUI;
            }
            return;
        }

        // Poll every tick for the GUI containing the nether star
        if (state == STATE_WAITING_GUI) {
            timeoutCounter++;

            // Safety timeout — reset if GUI never appeared
            if (timeoutCounter >= TIMEOUT_TICKS) {
                state = STATE_IDLE;
                return;
            }

            if (client.currentScreen instanceof HandledScreen<?> handledScreen) {
                ScreenHandler handler = handledScreen.getScreenHandler();
                List<Slot> slots = handler.slots;

                for (Slot slot : slots) {
                    if (slot.hasStack() && slot.getStack().isOf(Items.NETHER_STAR)) {
                        // Click the nether star slot (left-click)
                        client.interactionManager.clickSlot(
                                handler.syncId,
                                slot.id,
                                0,
                                SlotActionType.PICKUP,
                                client.player
                        );

                        // Close the GUI immediately after clicking
                        client.setScreen(null);
                        state = STATE_IDLE;
                        return;
                    }
                }
                // GUI is open but nether star not found yet — keep waiting
            }
            // No GUI open yet — keep waiting (until timeout)
        }
    }
}
