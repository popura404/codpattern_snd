package com.cdp.codpattern.snd.gametest;

import com.cdp.codpattern.snd.SndMatchRules;
import com.electronwill.nightconfig.core.CommentedConfig;
import net.minecraftforge.common.ForgeConfigSpec;

import java.util.HashSet;
import java.util.Map;

/** Short match clocks without writing the server's auto-saved config or racing its file watcher. */
final class SndTestRules {
    private SndTestRules() { }

    static synchronized void withSettings(Map<String, Integer> overrides, Runnable action) {
        try {
            var specField = SndMatchRules.class.getDeclaredField("SPEC");
            specField.setAccessible(true);
            var spec = (ForgeConfigSpec) specField.get(null);
            var configField = ForgeConfigSpec.class.getDeclaredField("childConfig");
            configField.setAccessible(true);
            var original = configField.get(spec);
            if (original == null) throw new IllegalStateException("Server rules have not loaded");

            var memory = CommentedConfig.inMemory();
            var remaining = new HashSet<>(overrides.keySet());
            for (var field : SndMatchRules.class.getDeclaredFields()) {
                if (field.getType() != ForgeConfigSpec.IntValue.class) continue;
                field.setAccessible(true);
                var value = (ForgeConfigSpec.IntValue) field.get(null);
                memory.set(value.getPath(), overrides.getOrDefault(field.getName(), value.get()));
                remaining.remove(field.getName());
            }
            if (!remaining.isEmpty()) throw new IllegalArgumentException("Unknown test rules: " + remaining);
            spec.correct(memory);

            // Directly replace only the config backing store. set/restore on an IntValue backed by
            // a FileConfig auto-saves each field and lets Forge reload half-applied test settings.
            configField.set(spec, memory);
            spec.afterReload();
            try {
                action.run();
            } finally {
                configField.set(spec, original);
                spec.afterReload();
            }
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException("Cannot isolate GameTest match settings", failure);
        }
    }
}
