package com.github.xandergos.terraindiffusionmc.weather.sun;

import com.github.xandergos.terraindiffusionmc.mixin.sun.AttributeTrackSamplerAccessor;
import net.minecraft.core.Holder;
import net.minecraft.util.KeyframeTrackSampler;
import net.minecraft.world.attribute.EnvironmentAttribute;
import net.minecraft.world.attribute.EnvironmentAttributeLayer;
import net.minecraft.world.attribute.EnvironmentAttributes;
import net.minecraft.world.attribute.SpatialAttributeInterpolator;
import net.minecraft.world.attribute.modifier.AttributeModifier;
import net.minecraft.world.clock.ClockManager;
import net.minecraft.world.clock.WorldClock;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.timeline.AttributeTrackSampler;

/**
 * One track of an overworld-clock timeline, sampled at the local sun's timeline tick of the queried position
 * ({@link LocalSun#localTicks}); the sun, moon and star angles are the phase of the local day ({@link LocalSun#sunAngleDeg}:
 * uniform in time, above the horizon exactly while the real sun is; the moon opposite). With the
 * climate sun off it samples the global clock, exactly as the wrapped vanilla sampler.
 */
@SuppressWarnings({"rawtypes", "unchecked"})
public final class LocalTimelineLayer<V> implements EnvironmentAttributeLayer.Positional<V> {
    private static final int TRACK = 0, SUN = 1, MOON = 2, STAR = 3;

    private final Level level;
    private final Holder<WorldClock> clock;
    private final ClockManager clocks;
    private final AttributeModifier modifier;
    private final KeyframeTrackSampler sampler;
    private final int kind;

    public LocalTimelineLayer(Level level, EnvironmentAttribute<V> attribute, AttributeTrackSampler<V, ?> inner) {
        AttributeTrackSamplerAccessor a = (AttributeTrackSamplerAccessor) inner;
        this.level = level;
        this.clock = a.terrainDiffusion$clock();
        this.clocks = a.terrainDiffusion$clockManager();
        this.modifier = a.terrainDiffusion$modifier();
        this.sampler = a.terrainDiffusion$argumentSampler();
        this.kind = attribute == EnvironmentAttributes.SUN_ANGLE ? SUN
                : attribute == EnvironmentAttributes.MOON_ANGLE ? MOON
                : attribute == EnvironmentAttributes.STAR_ANGLE ? STAR : TRACK;
    }

    @Override
    public V applyPositional(V value, Vec3 pos, SpatialAttributeInterpolator interpolator) {
        return at(value, pos.x, pos.z);
    }

    /** The value for position-free reads: at the world spawn ({@link LocalSun#refX}). */
    public V atReference(V value) {
        return at(value, LocalSun.refX(level), LocalSun.refZ(level));
    }

    /** The value at block coordinates (x, z). */
    public V at(V value, double bx, double bz) {
        long ticks = clocks.getTotalTicks(clock);
        if (!LocalSun.active(level)) return (V) modifier.apply(value, sampler.sample(ticks));
        if (kind != TRACK) {
            float sun = LocalSun.sunAngleDeg(level, ticks, bx, bz);
            float a = kind == MOON ? (sun + 180f) % 360f : sun;
            return (V) modifier.apply(value, Float.valueOf(a));
        }
        return (V) modifier.apply(value, sampler.sample(LocalSun.localTicks(level, ticks, bx, bz)));
    }
}
