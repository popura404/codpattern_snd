package com.cdp.codpattern.snd;

/** Mode accents and team colors from the viewing player's perspective. */
public final class SndTheme {
    public static final int ACCENT = 0xFFFF922E;
    public static final int DARK = 0xFF753710;
    public static final int LIGHT = 0xFFFFBF75;
    public static final int FRIENDLY = 0xFF72BEFF;
    public static final int HOSTILE = 0xFFFF7975;
    public static final int NEUTRAL = 0xFFF3F3F3;

    public static int teamColor(String team, String viewerTeam) {
        if (!isTeam(team) || !isTeam(viewerTeam)) return NEUTRAL;
        return team.equals(viewerTeam) ? FRIENDLY : HOSTILE;
    }

    private static boolean isTeam(String team) {
        return "red".equals(team) || "blue".equals(team);
    }

    private SndTheme() { }
}
