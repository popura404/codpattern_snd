package com.cdp.codpattern.snd.client;

import com.cdp.codpattern.snd.SndAddon;
import com.cdp.codpattern.snd.network.SndSpectatorNetwork;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.event.lifecycle.FMLClientSetupEvent;

@Mod.EventBusSubscriber(modid = SndAddon.MOD_ID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.MOD)
public final class SndSpectatorSetup {
    private SndSpectatorSetup() { }
    @SubscribeEvent public static void setup(FMLClientSetupEvent event) {
        SndSpectatorNetwork.installClientHandler(SndSpectatorClient::receive);
    }
}
