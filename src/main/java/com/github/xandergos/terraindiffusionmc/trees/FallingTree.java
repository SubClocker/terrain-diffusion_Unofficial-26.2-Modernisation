package com.github.xandergos.terraindiffusionmc.trees;

import com.github.xandergos.terraindiffusionmc.trees.block.BranchBlock;
import com.github.xandergos.terraindiffusionmc.trees.block.LivingWoodBlock;
import com.github.xandergos.terraindiffusionmc.trees.block.TrunkBlock;
import com.github.xandergos.terraindiffusionmc.trees.core.Dirs;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.fabricmc.fabric.api.networking.v1.EntityTrackingEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Registry;
import net.minecraft.core.particles.BlockParticleOption;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.List;

/**
 * A tree or limb on its way down. A trunk turns about its hinge like a rod standing on its end (angle a:
 * {@code a'' = 3 g sin a / 2 L}), a limb falls; both stop where the wood meets the ground. The server works out the
 * end of the fall once, both sides run the same few numbers, so nothing is sent while it falls. When it lies, the
 * logs are dropped along it.
 */
public class FallingTree extends Entity {
    /** Blocks a second squared, as things fall in the game's world of one-metre blocks. */
    private static final float GRAVITY = 14f;
    /** Ticks it lies before it is gone. */
    public static final int REST = 8;

    public static EntityType<FallingTree> TYPE;

    /** The shape and way of a fall, sent once to every player who sees it. */
    public record Fall(int entity, boolean tilt, float dirX, float dirZ, float length, float end, int[] cells,
                       BlockState[] states) implements CustomPacketPayload {
        public static final Type<Fall> ID = new Type<>(Identifier.fromNamespaceAndPath("terrain-diffusion-mc", "falling_tree"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Fall> CODEC = StreamCodec.of((b, f) -> {
            b.writeVarInt(f.entity);
            b.writeBoolean(f.tilt);
            b.writeFloat(f.dirX);
            b.writeFloat(f.dirZ);
            b.writeFloat(f.length);
            b.writeFloat(f.end);
            b.writeVarInt(f.cells.length);
            for (int i = 0; i < f.cells.length; i++) {
                b.writeMedium(f.cells[i]);
                b.writeVarInt(Block.getId(f.states[i]));
            }
        }, b -> {
            int id = b.readVarInt();
            boolean tilt = b.readBoolean();
            float x = b.readFloat(), z = b.readFloat(), l = b.readFloat(), e = b.readFloat();
            int n = Math.min(b.readVarInt(), 2 * TreeCells.MAX_CELLS);
            int[] cells = new int[n];
            BlockState[] states = new BlockState[n];
            for (int i = 0; i < n; i++) {
                cells[i] = b.readUnsignedMedium();
                states[i] = Block.stateById(b.readVarInt());
            }
            return new Fall(id, tilt, x, z, l, e, cells, states);
        });

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return ID;
        }

        static int cell(int x, int y, int z) {
            return (y + 128 & 255) << 16 | (x + 128 & 255) << 8 | z + 128 & 255;
        }

        public static int x(int c) {
            return (c >> 8 & 255) - 128;
        }

        public static int y(int c) {
            return (c >> 16 & 255) - 128;
        }

        public static int z(int c) {
            return (c & 255) - 128;
        }

        /** Angle (radians) or drop (blocks) at every tick until the end. */
        public float[] course() {
            java.util.ArrayList<Float> l = new java.util.ArrayList<>();
            float a = tilt ? 0.04f : 0f, v = tilt ? 0.06f : 0f;
            float k = tilt ? 1.5f * GRAVITY / Math.max(2f, length) : GRAVITY;
            l.add(0f);
            for (int t = 0; t < 200 && a < end; t++) {
                for (int s = 0; s < 4; s++) {
                    v += (tilt ? k * (float) Math.sin(a) : k) * 0.0125f;
                    a += v * 0.0125f;
                }
                l.add(Math.min(a, end));
            }
            float[] out = new float[l.size()];
            for (int i = 0; i < out.length; i++) out[i] = l.get(i);
            return out;
        }
    }

    /** Falls received by this client, by entity id. */
    public static final Int2ObjectOpenHashMap<Fall> RECEIVED = new Int2ObjectOpenHashMap<>();

    private Fall fall;
    private float[] course;
    private List<ItemStack> items = List.of();

    public FallingTree(EntityType<? extends FallingTree> type, Level level) {
        super(type, level);
        noPhysics = true;
    }

    public static void register() {
        Identifier id = Identifier.fromNamespaceAndPath("terrain-diffusion-mc", "falling_tree");
        TYPE = Registry.register(BuiltInRegistries.ENTITY_TYPE, id, EntityType.Builder.<FallingTree>of(FallingTree::new, MobCategory.MISC)
                .noSave().noSummon().sized(0.5f, 0.5f).clientTrackingRange(10).updateInterval(200)
                .build(ResourceKey.create(Registries.ENTITY_TYPE, id)));
        PayloadTypeRegistry.clientboundPlay().register(Fall.ID, Fall.CODEC);
        EntityTrackingEvents.START_TRACKING.register((entity, player) -> {
            if (entity instanceof FallingTree t && t.fall != null) ServerPlayNetworking.send(player, t.fall);
        });
    }

    /** Lets the wood and leaves fall. {@code from} is where the feller stands, or null. */
    static void start(ServerLevel level, BlockPos hinge, BlockState cut, Long2ObjectLinkedOpenHashMap<BlockState> wood,
                      Long2ObjectLinkedOpenHashMap<BlockState> leaves, List<ItemStack> items, Vec3 from) {
        if (cut.getBlock() instanceof TrunkBlock) hinge = TrunkBlock.core(cut, hinge);
        // where the weight is, and how long the piece is
        double mx = 0, mz = 0, mass = 0, top = 1;
        for (var e : wood.long2ObjectEntrySet()) {
            BlockPos p = BlockPos.of(e.getLongKey());
            double m = TreeCells.volume(e.getValue());
            mx += m * (p.getX() - hinge.getX());
            mz += m * (p.getZ() - hinge.getZ());
            mass += m;
            top = Math.max(top, p.getY() - hinge.getY());
        }
        for (long k : leaves.keySet()) {
            mx += 0.02 * (BlockPos.getX(k) - hinge.getX());
            mz += 0.02 * (BlockPos.getZ(k) - hinge.getZ());
            mass += 0.02;
        }
        if (mass > 0) {
            mx /= mass;
            mz /= mass;
        }
        boolean upright = cut.getBlock() instanceof TrunkBlock || cut.getValue(BranchBlock.FROM) == Dirs.DOWN
                || Dirs.DY[cut.getValue(BranchBlock.FROM)] < 0;
        boolean tilt = upright && top >= 3 && Math.hypot(mx, mz) < 0.8 * top;
        double dx = mx * 1.5, dz = mz * 1.5;
        if (from != null) {
            // away from whoever cuts, unless the tree leans hard the other way
            double ax = hinge.getX() + 0.5 - from.x, az = hinge.getZ() + 0.5 - from.z, l = Math.max(0.01, Math.hypot(ax, az));
            dx += ax / l;
            dz += az / l;
        }
        double l = Math.hypot(dx, dz);
        if (l < 0.05) {
            double a = level.getRandom().nextDouble() * Math.PI * 2;
            dx = Math.cos(a);
            dz = Math.sin(a);
            l = 1;
        }
        dx /= l;
        dz /= l;

        int n = wood.size() + leaves.size(), i = 0;
        int[] cells = new int[n];
        BlockState[] states = new BlockState[n];
        for (var part : List.of(wood, leaves)) {
            for (var e : part.long2ObjectEntrySet()) {
                BlockPos p = BlockPos.of(e.getLongKey());
                cells[i] = Fall.cell(p.getX() - hinge.getX(), p.getY() - hinge.getY(), p.getZ() - hinge.getZ());
                states[i++] = e.getValue();
            }
        }
        float end = end(level, hinge, wood, tilt, dx, dz);
        FallingTree t = new FallingTree(TYPE, level);
        t.setPos(hinge.getX() + 0.5, hinge.getY(), hinge.getZ() + 0.5);
        t.fall = new Fall(t.getId(), tilt, (float) dx, (float) dz, (float) top, end, cells, states);
        t.course = t.fall.course();
        t.items = items;
        if (!TreeSettings.fallingShown()) {
            t.land(level);
            return;
        }
        level.addFreshEntity(t);
        level.playSound(null, hinge, SoundEvents.WOOD_BREAK, SoundSource.BLOCKS, 1.6f, 0.5f);
    }

    /** How far it can turn (radians) or drop (blocks) before the wood meets firm ground. */
    private static float end(ServerLevel level, BlockPos hinge, Long2ObjectLinkedOpenHashMap<BlockState> wood, boolean tilt, double dx, double dz) {
        int step = Math.max(1, wood.size() / 160), i = 0;
        java.util.ArrayList<int[]> probes = new java.util.ArrayList<>();
        for (long k : wood.keySet()) {
            if (i++ % step == 0) probes.add(new int[]{BlockPos.getX(k) - hinge.getX(), BlockPos.getY(k) - hinge.getY(), BlockPos.getZ(k) - hinge.getZ()});
        }
        BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
        if (!tilt) {
            for (int d = 1; d < 48; d++) {
                int hit = 0;
                for (int[] c : probes) {
                    if (firm(level, p.set(hinge.getX() + c[0], hinge.getY() + c[1] - d, hinge.getZ() + c[2]))) hit++;
                }
                if (hit > 0) return Math.max(0.3f, d - 0.6f);
            }
            return 48f;
        }
        for (int a = 14; a <= 128; a += 2) {
            double s = Math.sin(Math.toRadians(a)), c = Math.cos(Math.toRadians(a));
            int hit = 0;
            for (int[] q : probes) {
                double along = q[0] * dx + q[2] * dz, side = -q[0] * dz + q[2] * dx, y = q[1];
                if (y < 2) continue;
                double h = along * c + y * s, v = y * c - along * s;
                p.set((int) Math.floor(hinge.getX() + 0.5 + h * dx - side * dz), (int) Math.floor(hinge.getY() + 0.3 + v),
                        (int) Math.floor(hinge.getZ() + 0.5 + h * dz + side * dx));
                if (firm(level, p)) hit++;
            }
            // branches break off; the trunk comes to lie on them
            if (hit > Math.max(1, probes.size() / 14)) return (float) Math.toRadians(a);
        }
        return (float) Math.toRadians(128);
    }

    private static boolean firm(ServerLevel level, BlockPos p) {
        if (!level.isLoaded(p)) return true;
        BlockState s = level.getBlockState(p);
        return s.isSolid() && !(s.getBlock() instanceof LeavesBlock) && !(s.getBlock() instanceof LivingWoodBlock);
    }

    /** The fall this entity shows; on a client once it has arrived. */
    public Fall fall() {
        if (fall == null && level().isClientSide()) {
            fall = RECEIVED.remove(getId());
            if (fall != null) course = fall.course();
        }
        return fall;
    }

    /** Angle or drop, between ticks. */
    public float at(float partial) {
        if (course == null) return 0;
        float t = Math.min(course.length - 1, tickCount + partial);
        int i = (int) t;
        float a = course[i], b = course[Math.min(course.length - 1, i + 1)];
        return a + (b - a) * (t - i);
    }

    @Override
    public void tick() {
        if (fall() == null) return;
        if (level() instanceof ServerLevel server && tickCount >= course.length - 1) {
            if (tickCount == course.length - 1) {
                level().playSound(null, blockPosition(), SoundEvents.WOOD_FALL, SoundSource.BLOCKS, Math.min(4f, 1f + fall.length / 8f), 0.6f);
                level().playSound(null, blockPosition(), SoundEvents.AZALEA_LEAVES_BREAK, SoundSource.BLOCKS, Math.min(4f, 1f + fall.length / 8f), 0.7f);
            }
            if (tickCount >= course.length - 1 + REST) {
                land(server);
                discard();
            }
        }
    }

    private void land(ServerLevel level) {
        var random = level.getRandom();
        double s = fall.tilt ? Math.sin(fall.end) : 0, c = fall.tilt ? Math.cos(fall.end) : 1;
        int n = fall.cells.length;
        for (int i = 0; i < Math.min(60, n); i++) {
            Vec3 p = place(random.nextInt(n), s, c);
            BlockState b = fall.states[random.nextInt(n)];
            level.sendParticles(new BlockParticleOption(ParticleTypes.BLOCK, b), p.x, p.y + 0.5, p.z, 6, 0.6, 0.3, 0.6, 0.05);
        }
        for (ItemStack stack : items) {
            int left = stack.getCount();
            while (left > 0) {
                int k = Math.min(left, 1 + stack.getCount() / 5);
                Vec3 v = place(random.nextInt(n), s, c);
                BlockPos.MutableBlockPos p = BlockPos.containing(v).mutable();
                for (int i = 0; i < 24 && firm(level, p); i++) p.move(0, 1, 0);
                Block.popResource(level, p, stack.copyWithCount(k));
                left -= k;
            }
        }
        items = List.of();
    }

    private Vec3 place(int i, double s, double c) {
        int q = fall.cells[i];
        double x = Fall.x(q), y = Fall.y(q), z = Fall.z(q);
        if (!fall.tilt) return new Vec3(getX() + x, getY() + y - fall.end, getZ() + z);
        double along = x * fall.dirX + z * fall.dirZ, side = -x * fall.dirZ + z * fall.dirX;
        double h = along * c + y * s, v = y * c - along * s;
        return new Vec3(getX() + h * fall.dirX - side * fall.dirZ, getY() + v, getZ() + h * fall.dirZ + side * fall.dirX);
    }

    public AABB reach() {
        double r = fall == null ? 2 : fall.length + 12;
        return new AABB(getX() - r, getY() - r - 20, getZ() - r, getX() + r, getY() + r, getZ() + r);
    }

    @Override
    public boolean shouldRenderAtSqrDistance(double d) {
        return d < 160 * 160;
    }

    @Override
    protected void defineSynchedData(SynchedEntityData.Builder builder) {
    }

    @Override
    public boolean hurtServer(ServerLevel level, DamageSource source, float damage) {
        return false;
    }

    @Override
    protected void readAdditionalSaveData(ValueInput input) {
        discard();
    }

    @Override
    protected void addAdditionalSaveData(ValueOutput output) {
    }

    @Override
    public void onRemoval(RemovalReason reason) {
        // unloaded on the way down: nothing is lost
        if (level() instanceof ServerLevel server && !items.isEmpty() && fall != null) {
            for (ItemStack i : items) Block.popResource(server, blockPosition(), i);
            items = List.of();
        }
        super.onRemoval(reason);
    }
}
