package com.cdp.codpattern.snd.deploy;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;

import java.util.UUID;

/** Server snapshot for one open tool; coordinates and stored fields never come from the screen. */
public record SndDeployView(UUID session, String selected, String name, String dimension, SndDeployService.Field field,
                            String first, String second, boolean pending, boolean editable, Component stored,
                            Component feedback) {
    void write(FriendlyByteBuf buf) {
        buf.writeUUID(session);
        buf.writeUtf(selected, 100);
        buf.writeUtf(name, 100);
        buf.writeUtf(dimension);
        buf.writeEnum(field);
        buf.writeUtf(first, 96);
        buf.writeUtf(second, 96);
        buf.writeBoolean(pending);
        buf.writeBoolean(editable);
        buf.writeComponent(stored);
        buf.writeComponent(feedback);
    }

    static SndDeployView read(FriendlyByteBuf buf) {
        return new SndDeployView(buf.readUUID(), buf.readUtf(100), buf.readUtf(100), buf.readUtf(),
                buf.readEnum(SndDeployService.Field.class), buf.readUtf(96), buf.readUtf(96), buf.readBoolean(),
                buf.readBoolean(), buf.readComponent(), buf.readComponent());
    }
}
