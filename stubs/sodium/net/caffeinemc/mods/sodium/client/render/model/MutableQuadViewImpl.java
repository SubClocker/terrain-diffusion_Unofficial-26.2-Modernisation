// Compile-time stand-in: only the names that mixin.sodium uses. Not packaged; Sodium supplies the real class.
package net.caffeinemc.mods.sodium.client.render.model;

public abstract class MutableQuadViewImpl {
    public int getTag() {
        throw new AssertionError();
    }

    public MutableQuadViewImpl setLight(int vertex, int light) {
        throw new AssertionError();
    }
}
