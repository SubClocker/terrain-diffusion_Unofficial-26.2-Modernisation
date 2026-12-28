package com.github.xandergos.terraindiffusionmc.client.ambient;

/**
 * The files of wind and running water in {@code sounds/nature/} (scripts/generate_nature_sounds.py): pieces, which are laid
 * end over end and so have no loop to learn, and events, single things that happen. No game classes.
 */
public enum NatureKind {
    // pieces: files, loudness of the file (dB(A) under full scale); how much louder it is an octave higher (dB(A)), where that is
    // more than 2, and how much more the deep in it counts where it is loud than dB(A) say
    BROAD_SOFT(4, -22.1f), BROAD_HARD(4, -20.4f), NEEDLES_LOW(4, -21.3f, 2.4f, 0f), NEEDLES_HIGH(4, -19.7f), ASPEN(4, -22.3f), PALM(3, -22.6f), TWIGS(4, -21.4f, 2.7f, 0f),
    GRASS_SOFT(3, -20.7f), GRASS_DRY(4, -21.2f), SAND(3, -20.9f), SNOW(2, -21.5f),
    EAR(3, -28.8f, 4.5f, 8f), AIR(3, -24.6f, 3.6f, 0f), WHISTLE(3, -21.7f, 2.8f, 0f), HUM(2, -28.2f, 6.5f, 0f),
    BROOK(5, -22.8f), RIFFLE(4, -20.8f), RAPID(4, -22.1f), WHITE(4, -20.6f), FALL(3, -18.7f), FALL_DEEP(3, -28.2f, 5f, 8f), PATTER(3, -23.1f),
    // events: files, loudness of their loudest quarter of a second, length (s)
    FLUTTER(6, -25.6f, 1.15f), KNOCK(6, -26.4f, 1.15f), CREAK(4, -27.4f, 1.85f), SCUTTLE(6, -27.6f, 1.35f), REED(5, -25.4f, 1.05f),
    STREAK(3, -24.1f, 2.85f), GRAINS(4, -27.6f, 0.95f), TRICKLE(6, -24.8f, 1.45f), LEAF_DRIP(5, -29.5f, 0.50f);

    /** Length of a piece (s) and of the fade at either end of it. */
    public static final float PIECE = 196608 / 44100f, FADE = 1f;

    public final int files;
    /** Loudness of the file, dB(A) under full scale. */
    public final float level;
    /** Length (s). */
    public final float seconds;
    public final boolean event;

    /** dB(A) more for an octave up. */
    public final float rise;
    /** How much louder it counts than its dB(A). */
    public final float deep;

    NatureKind(int files, float level) {
        this(files, level, 0, 0);
    }

    NatureKind(int files, float level, float rise, float deep) {
        this(files, level, PIECE, false, rise, deep);
    }

    NatureKind(int files, float level, float seconds) {
        this(files, level, seconds, true, 0, 0);
    }

    NatureKind(int files, float level, float seconds, boolean event, float rise, float deep) {
        this.files = files;
        this.level = level;
        this.seconds = seconds;
        this.event = event;
        this.rise = rise;
        this.deep = deep;
    }

    /** The file of variant k (from 0). */
    public String file(int k) {
        return name().toLowerCase(java.util.Locale.ROOT) + "_" + (k + 1);
    }
}
