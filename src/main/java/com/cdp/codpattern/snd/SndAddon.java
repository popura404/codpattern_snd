package com.cdp.codpattern.snd;

import com.cdp.codpattern.app.match.ModeModules;
import com.cdp.codpattern.snd.c4.SndC4Content;
import com.cdp.codpattern.snd.deploy.SndDeploymentTool;
import com.cdp.codpattern.snd.network.SndBombNetwork;
import com.cdp.codpattern.snd.network.SndKillFeedNetwork;
import com.cdp.codpattern.snd.network.SndSpectatorNetwork;
import com.cdp.codpattern.snd.room.SndMap;
import net.minecraftforge.fml.ModLoadingContext;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.config.ModConfig;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;

@Mod(SndAddon.MOD_ID)
public final class SndAddon {
    public static final String MOD_ID = "codpattern_snd";
    public static final String GAME_TYPE = "searchanddestroy";

    public SndAddon() {
        SndMap.registerPlayerRecovery();
        ModLoadingContext.get().registerConfig(ModConfig.Type.SERVER, SndMatchRules.SPEC);
        SndDeploymentTool.register(FMLJavaModLoadingContext.get().getModEventBus());
        SndC4Content.register(FMLJavaModLoadingContext.get().getModEventBus());
        SndBombNetwork.register();
        SndSpectatorNetwork.register();
        SndKillFeedNetwork.register();
        ModeModules.contribute(SndModeModule.INSTANCE);
    }
}
