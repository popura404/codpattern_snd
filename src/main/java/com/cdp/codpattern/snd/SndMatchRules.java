package com.cdp.codpattern.snd;

import com.cdp.codpattern.app.tdm.service.PhaseStateMachine;
import net.minecraftforge.common.ForgeConfigSpec;

/** The room takes one rules snapshot per match, including all of its rounds. */
public record SndMatchRules(int firstWarmupTicks, int warmupTicks, int actionTicks, int roundResultTicks, int matchResultTicks,
                            int roundsToWin, int plantTicks, int defuseTicks, int fuseTicks) {
    private static final ForgeConfigSpec.IntValue FIRST_WARMUP;
    private static final ForgeConfigSpec.IntValue WARMUP;
    private static final ForgeConfigSpec.IntValue ACTION;
    private static final ForgeConfigSpec.IntValue ROUND_RESULT;
    private static final ForgeConfigSpec.IntValue MATCH_RESULT;
    private static final ForgeConfigSpec.IntValue WINS;
    private static final ForgeConfigSpec.IntValue PLANT;
    private static final ForgeConfigSpec.IntValue DEFUSE;
    private static final ForgeConfigSpec.IntValue FUSE;
    static final ForgeConfigSpec SPEC;

    static {
        var builder = new ForgeConfigSpec.Builder();
        builder.push("match");
        FIRST_WARMUP = builder.comment("Preparation before round 1 of every new match.")
                .defineInRange("firstWarmupSeconds", 15, 1, 120);
        WARMUP = builder.defineInRange("warmupSeconds", 5, 1, 120);
        ACTION = builder.defineInRange("actionSeconds", 120, 1, 1800);
        ROUND_RESULT = builder.comment("Time to display the round result before the next round's preparation.")
                .defineInRange("roundResultSeconds", 3, 1, 120);
        MATCH_RESULT = builder.comment("Total time for all three final match result pages.")
                .defineInRange("matchResultSeconds", PhaseStateMachine.END_PHASE_TOTAL_TICKS / 20, 1, 120);
        WINS = builder.defineInRange("roundsToWin", 6, 1, 30);
        PLANT = builder.defineInRange("plantSeconds", 5, 1, 120);
        DEFUSE = builder.defineInRange("defuseSeconds", 5, 1, 120);
        FUSE = builder.defineInRange("fuseSeconds", 45, 1, 600);
        builder.pop();
        SPEC = builder.build();
    }

    public static SndMatchRules current() {
        return new SndMatchRules(FIRST_WARMUP.get() * 20, WARMUP.get() * 20, ACTION.get() * 20, ROUND_RESULT.get() * 20,
                MATCH_RESULT.get() * 20, WINS.get(), PLANT.get() * 20, DEFUSE.get() * 20, FUSE.get() * 20);
    }
}
