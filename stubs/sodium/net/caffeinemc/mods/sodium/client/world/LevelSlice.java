// Compile-time stand-in: only the names that mixin.sodium uses. Not packaged; Sodium supplies the real class.
package net.caffeinemc.mods.sodium.client.world;

public final class LevelSlice {
    public static int getLocalSectionIndex(int x, int y, int z) {
        throw new AssertionError();
    }
}
