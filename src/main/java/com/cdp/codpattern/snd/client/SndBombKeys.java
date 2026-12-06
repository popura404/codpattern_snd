package com.cdp.codpattern.snd.client;

import com.cdp.codpattern.snd.SndAddon;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RegisterKeyMappingsEvent;
import net.minecraftforge.client.settings.KeyConflictContext;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.lwjgl.glfw.GLFW;

@Mod.EventBusSubscriber(modid = SndAddon.MOD_ID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.MOD)
public final class SndBombKeys {
    public static final KeyMapping INTERACT = new KeyMapping("key.codpattern_snd.interact",
            KeyConflictContext.IN_GAME, InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_F, "key.categories.codpattern_snd");
    public static final KeyMapping DROP = new KeyMapping("key.codpattern_snd.drop",
            KeyConflictContext.IN_GAME, InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_G, "key.categories.codpattern_snd");

    private SndBombKeys() { }

    @SubscribeEvent
    public static void register(RegisterKeyMappingsEvent event) {
        event.register(INTERACT);
        event.register(DROP);
    }
}
