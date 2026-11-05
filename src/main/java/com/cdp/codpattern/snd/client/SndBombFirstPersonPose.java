package com.cdp.codpattern.snd.client;

/** Read-only presentation state shared by the hand renderer and client verification tools. */
public record SndBombFirstPersonPose(Phase phase, Action action, float animationSeconds,
                                    float visibility, long actionStartedTick) {
    public enum Phase { HIDDEN, ACTIVE, CANCELING, COMPLETING }
    public enum Action { NONE, PLANT, DEFUSE }

    public static final SndBombFirstPersonPose HIDDEN =
            new SndBombFirstPersonPose(Phase.HIDDEN, Action.NONE, 0, 0, -1);

    public boolean overridesHands() { return phase != Phase.HIDDEN; }
    public boolean defusing() { return action == Action.DEFUSE; }
}
