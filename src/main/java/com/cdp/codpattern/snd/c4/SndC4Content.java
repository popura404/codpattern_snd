package com.cdp.codpattern.snd.c4;

import com.cdp.codpattern.snd.SndAddon;
import com.phasetranscrystal.fpsmatch.common.item.FPSMCreativeModeTabRegister;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.item.Item;
import net.minecraftforge.event.BuildCreativeModeTabContentsEvent;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegistryObject;

public final class SndC4Content {
    private static final DeferredRegister<Item> ITEMS = DeferredRegister.create(ForgeRegistries.ITEMS, SndAddon.MOD_ID);
    private static final DeferredRegister<EntityType<?>> ENTITIES = DeferredRegister.create(ForgeRegistries.ENTITY_TYPES, SndAddon.MOD_ID);

    public static final RegistryObject<SndC4Item> C4 = ITEMS.register("c4", SndC4Item::new);
    public static final RegistryObject<EntityType<SndC4Entity>> C4_ENTITY = ENTITIES.register("c4_objective",
            () -> EntityType.Builder.<SndC4Entity>of(SndC4Entity::new, MobCategory.MISC)
                    .sized(.6f, .25f).noSave().noSummon().fireImmune()
                    .clientTrackingRange(0).updateInterval(Integer.MAX_VALUE)
                    .setShouldReceiveVelocityUpdates(false).build(SndAddon.MOD_ID + ":c4_objective"));

    private SndC4Content() { }

    public static void register(IEventBus bus) {
        ITEMS.register(bus);
        ENTITIES.register(bus);
        bus.addListener(SndC4Content::addCreativeItem);
    }

    private static void addCreativeItem(BuildCreativeModeTabContentsEvent event) {
        if (FPSMCreativeModeTabRegister.CODPATTERN_TOOLS_AND_ITEMS_KEY.equals(event.getTabKey())) event.accept(C4);
    }
}
