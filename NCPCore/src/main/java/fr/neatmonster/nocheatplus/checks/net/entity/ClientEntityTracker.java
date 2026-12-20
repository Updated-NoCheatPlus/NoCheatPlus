/*
 * This program is free software: you can redistribute it and/or modify
 *   it under the terms of the GNU General Public License as published by
 *   the Free Software Foundation, either version 3 of the License, or
 *   (at your option) any later version.
 *
 *   This program is distributed in the hope that it will be useful,
 *   but WITHOUT ANY WARRANTY; without even the implied warranty of
 *   MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 *   GNU General Public License for more details.
 *
 *   You should have received a copy of the GNU General Public License
 *   along with this program.  If not, see <http://www.gnu.org/licenses/>.
 */
package fr.neatmonster.nocheatplus.checks.net.entity;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.bukkit.Location;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Player;

import fr.neatmonster.nocheatplus.checks.net.transaction.TransactionChannel;
import fr.neatmonster.nocheatplus.compat.bukkit.BridgeEntityType;
import fr.neatmonster.nocheatplus.compat.versions.ClientVersion;
import fr.neatmonster.nocheatplus.components.data.IData;
import fr.neatmonster.nocheatplus.components.data.IDataOnJoin;
import fr.neatmonster.nocheatplus.components.data.IDataOnLeave;
import fr.neatmonster.nocheatplus.logging.StaticLog;
import fr.neatmonster.nocheatplus.players.DataManager;
import fr.neatmonster.nocheatplus.players.IPlayerData;
import fr.neatmonster.nocheatplus.utilities.collision.CollisionUtil;

/**
 * Per-player picture of the entities that player’s client currently has.
 * <p>
 * Outgoing entity packets are not applied immediately. Each change is hung on
 * the transaction sequence in flight before the packet, and again on the next
 * one. The first run starts interpolation; the second run is the proof that
 * the client has processed the packet, because a transaction is sent after it
 * and the client answers transactions in order. The clock itself lives in
 * {@link TransactionChannel} so other checks can queue confirmations on it.
 */
public final class ClientEntityTracker implements IData, IDataOnJoin, IDataOnLeave {

    private static final double PUSH_EXPAND = 0.2D;
    private static boolean warned;

    private final Object lock = new Object();
    private final Map<Integer, ClientEntity> entities = new HashMap<Integer, ClientEntity>();
    private final Map<Integer, Outgoing> outgoing = new HashMap<Integer, Outgoing>();
    private final Map<Integer, Integer> pendingAttach = new HashMap<Integer, Integer>();
    private final Set<Integer> destroyedSincePing = new HashSet<Integer>();
    /** Rocket id to 1 until the in-flight move is checked, then 0 while it counts. */
    private final Map<Integer, Integer> fireworks = new HashMap<Integer, Integer>();

    private TransactionChannel channel;
    private int generation;
    private int selfId = -1;
    private int vehicleId = -1;
    private int serverVehicleId = -1;
    private int clockSent;
    private boolean active;
    private boolean sawClientTickEnd;
    /** The packet being sent completes a rocket attach. A ping is written immediately after it. */
    private boolean bracketPing;
    private ClientEntity attackTarget;
    private long attackTime;
    /** Server ticks that stepped interpolation. Used when this client does not send tick-end. */
    private int serverTicks;
    /** Real 1.21.2+ tick-end packets that stepped interpolation. */
    private int realTickEnds;
    /**
     * Mob positions for one position packet, taken before a real tick-end steps.
     * A burst of client ticks can step the tracker before the earlier move is checked,
     * so the check takes the sample tagged with that move's destination.
     */
    private final ArrayDeque<PushSample> pushQueue = new ArrayDeque<PushSample>();
    private PushSample pushSample;
    private boolean positionSinceTickEnd;
    private double pendingPushX;
    private double pendingPushY;
    private double pendingPushZ;
    private static final int PUSH_QUEUE_LIMIT = 30;
    private static final double PUSH_SAMPLE_MATCH = 0.001D;

    @Override
    public boolean dataOnJoin(Player player, IPlayerData pData) {
        onJoin(player);
        return false;
    }

    @Override
    public boolean dataOnLeave(Player player, IPlayerData pData) {
        onLeave();
        return false;
    }

    public void onJoin(Player player) {
        synchronized (lock) {
            resetEntities();
            active = true;
            sawClientTickEnd = false;
            serverTicks = 0;
            realTickEnds = 0;
            try {
                selfId = player.getEntityId();
            }
            catch (Throwable ignored) {
                selfId = -1;
            }
            sendClock(player);
        }
    }

    public void onLeave() {
        synchronized (lock) {
            active = false;
            resetEntities();
            selfId = -1;
            channel = null;
        }
    }

    /** Drop client entities after a respawn or world change. The server sends them again. */
    public void invalidate() {
        synchronized (lock) {
            resetEntities();
        }
    }

    public void onEndOfTick(Player player) {
        synchronized (lock) {
            if (!active) {
                active = true;
                try {
                    selfId = player.getEntityId();
                }
                catch (Throwable ignored) {
                    selfId = -1;
                }
            }
            sendClock(player);
            // A real tick-end this server tick already stepped. Anything else, including a
            // client whose version was not known when an earlier tick-end arrived, steps here.
            // The flag is only for this server tick. A fake tick-end must not latch it on.
            if (!sawClientTickEnd || !clientSendsTickEnd(player)) {
                serverTicks++;
                for (ClientEntity entity : entities.values()) {
                    entity.clearPushPosition();
                }
                for (ClientEntity entity : entities.values()) {
                    entity.tick();
                }
            }
            sawClientTickEnd = false;
        }
    }

    /**
     * 26.3+ living entities use SteppedInterpolationHandler: {interpolation ticks, weight of a plain move}.
     * Both are the type's update interval, except a player, which spreads its 2-tick steps over 3 ticks.
     * Null keeps the three-step lerp.
     */
    private static int[] steppedInterpolation(Player player, ClientEntity.Kind kind, String typeName) {
        IPlayerData data = DataManager.getPlayerDataSafe(player);
        ClientVersion version = data == null ? null : data.getClientVersion();
        if (version == null || !version.isAtLeast(ClientVersion.V_26_3)) {
            return null;
        }
        // Every mob arrives in the generic spawn packet since 1.20.2, so the kind alone does not say living.
        final EntityType type = typeName == null ? null : BridgeEntityType.get(typeKey(typeName));
        if (kind != ClientEntity.Kind.LIVING && kind != ClientEntity.Kind.PLAYER && !BridgeEntityType.isLiving(type)) {
            return null;
        }
        if (kind == ClientEntity.Kind.PLAYER || type == EntityType.PLAYER) {
            return new int[] { 3, 2 };
        }
        if (type != null && (type == BridgeEntityType.ALLAY || type == BridgeEntityType.MANNEQUIN)) {
            return new int[] { 2, 2 };
        }
        return new int[] { 3, 3 };
    }

    /** True only for a client that sends its own tick-end. Older clients are stepped by the server tick. */
    private static boolean clientSendsTickEnd(Player player) {
        IPlayerData data = DataManager.getPlayerDataSafe(player);
        if (data == null) {
            return false;
        }
        ClientVersion version = data.getClientVersion();
        return version != null && version.isAtLeast(ClientVersion.V_1_21_2);
    }

    /**
     * One real tick-end. The client has already sent its move, so the push position is the
     * one before this step. Not called for ViaVersion's copy or on a server that has no packet.
     */
    public void onTickEnd() {
        synchronized (lock) {
            sawClientTickEnd = true;
            realTickEnds++;
            if (positionSinceTickEnd) {
                rememberPushSample();
                positionSinceTickEnd = false;
            }
            for (ClientEntity entity : entities.values()) {
                entity.capturePushPosition();
            }
            for (ClientEntity entity : entities.values()) {
                entity.tick();
            }
        }
    }

    /**
     * A position packet arrived. The real tick-end after it still has the mob positions from
     * the push that produced this packet, so the sample is tagged with the destination.
     */
    public void notePositionPacket(double x, double y, double z) {
        synchronized (lock) {
            pendingPushX = x;
            pendingPushY = y;
            pendingPushZ = z;
            positionSinceTickEnd = true;
        }
    }

    /**
     * Select the mob positions saved for the position packet at {@code x,y,z}.
     * That is the destination of the move whose push those mobs belong to.
     */
    public void takePushSample(double x, double y, double z) {
        synchronized (lock) {
            PushSample chosen = null;
            Iterator<PushSample> it = pushQueue.iterator();
            while (it.hasNext()) {
                PushSample sample = it.next();
                if (Math.abs(sample.x - x) <= PUSH_SAMPLE_MATCH
                        && Math.abs(sample.y - y) <= PUSH_SAMPLE_MATCH
                        && Math.abs(sample.z - z) <= PUSH_SAMPLE_MATCH) {
                    chosen = sample;
                }
            }
            if (chosen != null) {
                while (!pushQueue.isEmpty() && pushQueue.peekFirst() != chosen) {
                    pushQueue.removeFirst();
                }
                pushQueue.removeFirst();
            }
            pushSample = chosen;
        }
    }

    private void rememberPushSample() {
        Map<Integer, double[]> at = new HashMap<Integer, double[]>();
        for (ClientEntity entity : entities.values()) {
            if (!entity.hasPosition()) {
                continue;
            }
            at.put(Integer.valueOf(entity.getId()), new double[] {entity.getX(), entity.getY(), entity.getZ()});
        }
        if (pushQueue.size() >= PUSH_QUEUE_LIMIT) {
            pushQueue.removeFirst();
        }
        pushQueue.addLast(new PushSample(pendingPushX, pendingPushY, pendingPushZ, at));
    }

    /** Mob positions at one tick-end, tagged with the player position packet that preceded it. */
    private static final class PushSample {
        final double x;
        final double y;
        final double z;
        final Map<Integer, double[]> at;

        PushSample(double x, double y, double z, Map<Integer, double[]> at) {
            this.x = x;
            this.y = y;
            this.z = z;
            this.at = at;
        }
    }

    /**
     * One line for the entity-push comparison. {@code at} is the position the check just used.
     * {@code sent} is the last absolute position written into an outgoing packet, before the client interpolates it.
     */
    public String pushTrace(double atX, double atY, double atZ) {
        synchronized (lock) {
            ClientEntity best = null;
            Outgoing bestSent = null;
            double bestDistance = Double.MAX_VALUE;
            for (ClientEntity entity : entities.values()) {
                if (!entity.hasPosition()) {
                    continue;
                }
                double dx = entity.getX() - atX;
                double dy = entity.getY() - atY;
                double dz = entity.getZ() - atZ;
                double distance = dx * dx + dy * dy + dz * dz;
                if (distance < bestDistance) {
                    bestDistance = distance;
                    best = entity;
                    bestSent = outgoing.get(Integer.valueOf(entity.getId()));
                }
            }
            if (best == null) {
                return String.format(Locale.ROOT, "clock=server:%d,end:%d entity=none",
                        serverTicks, realTickEnds);
            }
            double sentX = bestSent == null ? 0.0D : bestSent.position.x;
            double sentY = bestSent == null ? 0.0D : bestSent.position.y;
            double sentZ = bestSent == null ? 0.0D : bestSent.position.z;
            return String.format(Locale.ROOT,
                    "clock=server:%d,end:%d steps=%d push=%s at=%.3f,%.3f,%.3f target=%.3f,%.3f,%.3f sent=%.3f,%.3f,%.3f",
                    serverTicks, realTickEnds, best.getSteps(), best.hasPushPosition(),
                    best.getX(), best.getY(), best.getZ(),
                    best.getTargetX(), best.getTargetY(), best.getTargetZ(),
                    sentX, sentY, sentZ);
        }
    }

    public void onSpawn(Player player, int id, UUID uuid, ClientEntity.Kind kind, String typeName, int typeId,
            double x, double y, double z, boolean positionKnown, Float yaw, Float pitch) {
        synchronized (lock) {
            ensureReady(player);
            if (isSelf(id)) {
                return;
            }
            if (destroyedSincePing.contains(Integer.valueOf(id))) {
                // The destroy is still queued. A new ping lets it run before this spawn.
                sendClock(player);
            }
            final Outgoing sent = new Outgoing();
            sent.uuid = uuid;
            sent.kind = kind == null ? ClientEntity.Kind.OBJECT : kind;
            sent.typeName = typeName;
            sent.typeId = typeId;
            sent.positionKnown = positionKnown;
            if (yaw != null) {
                sent.yaw = yaw.floatValue();
            }
            if (pitch != null) {
                sent.pitch = pitch.floatValue();
            }
            if (positionKnown) {
                sent.position.setAbsolute(x, y, z);
            }
            sent.firework = ClientEntity.isFireworkName(typeName);
            Integer attached = pendingAttach.remove(Integer.valueOf(id));
            if (sent.firework && attached != null && selfId != -1 && attached.intValue() == selfId) {
                sent.boosting = true;
            }
            if (sent.boosting) {
                bracketPing = true;
            }
            outgoing.put(Integer.valueOf(id), sent);
            final int token = generation;
            final int createdOn = clockSent;
            final double spawnX = sent.position.x;
            final double spawnY = sent.position.y;
            final double spawnZ = sent.position.z;
            final boolean spawnKnown = sent.positionKnown;
            final UUID spawnUuid = sent.uuid;
            final ClientEntity.Kind spawnKind = sent.kind;
            final String spawnType = sent.typeName;
            final int spawnTypeId = sent.typeId;
            final Float spawnYaw = yaw;
            final Float spawnPitch = pitch;
            final int[] interpolation = steppedInterpolation(player, sent.kind, sent.typeName);
            addTask(createdOn, new Runnable() {
                @Override
                public void run() {
                    if (token != generation) {
                        return;
                    }
                    ClientEntity entity = new ClientEntity(id);
                    if (interpolation != null) {
                        entity.useSteppedInterpolation(interpolation[0], interpolation[1]);
                    }
                    entity.spawn(spawnUuid, spawnKind, spawnType, spawnTypeId,
                            spawnX, spawnY, spawnZ, spawnKnown, spawnYaw, spawnPitch, sent.dead, sent.invisible);
                    entities.put(Integer.valueOf(id), entity);
                }
            });
            addTask(createdOn + 1, new Runnable() {
                @Override
                public void run() {
                    if (token != generation) {
                        return;
                    }
                    ClientEntity entity = entities.get(Integer.valueOf(id));
                    if (entity != null) {
                        entity.confirm(createdOn + 1);
                    }
                    if (sent.boosting) {
                        queueBoost(id, entity);
                    }
                }
            });
        }
    }

    public void onRelativeMove(Player player, int id, long dx, long dy, long dz, boolean hasPosition, Float yaw, Float pitch) {
        onRelativeMove(player, id, dx, dy, dz, hasPosition, yaw, pitch, null, false);
    }

    /** @param pathSteps 26.3+ stepped delta, each {dx, dy, dz, ticks}; the sum is {@code dx, dy, dz}. */
    public void onRelativeMove(Player player, int id, long dx, long dy, long dz, boolean hasPosition, Float yaw, Float pitch,
            long[][] pathSteps, boolean startImmediately) {
        synchronized (lock) {
            ensureReady(player);
            if (isSelf(id)) {
                return;
            }
            final Outgoing sent = outgoing.get(Integer.valueOf(id));
            if (sent == null) {
                return;
            }
            if (sent.hung == clockSent) {
                // Two relative moves cannot share one transaction, or the client interpolates both at once.
                sendClock(player);
            }
            if (hasPosition && sent.positionKnown) {
                sent.position.addEncoded(dx, dy, dz);
            }
            if (yaw != null) {
                sent.yaw = yaw.floatValue();
            }
            if (pitch != null) {
                sent.pitch = pitch.floatValue();
            }
            sent.hung = clockSent;
            queueRelative(id, dx, dy, dz, hasPosition, yaw, pitch, pathSteps, startImmediately);
        }
    }

    public void onAbsoluteMove(Player player, int id, double x, double y, double z,
            boolean relativeX, boolean relativeY, boolean relativeZ, Float yaw, Float pitch, boolean snap) {
        onAbsoluteMove(player, id, x, y, z, relativeX, relativeY, relativeZ, yaw, pitch, snap, null, false);
    }

    /** @param pathSteps 26.3+ position-sync path, each {x, y, z, ticks}, ending at {@code x, y, z}. */
    public void onAbsoluteMove(Player player, int id, double x, double y, double z,
            boolean relativeX, boolean relativeY, boolean relativeZ, Float yaw, Float pitch, boolean snap,
            double[][] pathSteps, boolean startImmediately) {
        synchronized (lock) {
            ensureReady(player);
            if (isSelf(id)) {
                return;
            }
            final Outgoing sent = outgoing.get(Integer.valueOf(id));
            if (sent == null) {
                return;
            }
            if (relativeX || relativeY || relativeZ) {
                if (!sent.positionKnown) {
                    return;
                }
                if (relativeX) {
                    x = sent.position.x + x;
                }
                if (relativeY) {
                    y = sent.position.y + y;
                }
                if (relativeZ) {
                    z = sent.position.z + z;
                }
            }
            sent.position.setAbsolute(x, y, z);
            sent.positionKnown = true;
            if (yaw != null) {
                sent.yaw = yaw.floatValue();
            }
            if (pitch != null) {
                sent.pitch = pitch.floatValue();
            }
            sent.hung = clockSent;
            queueAbsolute(id, x, y, z, yaw, pitch, snap,
                    relativeX || relativeY || relativeZ ? null : pathSteps, startImmediately);
        }
    }

    public void onDestroy(Player player, int[] ids) {
        if (ids == null || ids.length == 0) {
            return;
        }
        synchronized (lock) {
            ensureReady(player);
            final int[] copy = ids.clone();
            for (int index = 0; index < copy.length; index++) {
                Integer key = Integer.valueOf(copy[index]);
                outgoing.remove(key);
                pendingAttach.remove(key);
                destroyedSincePing.add(key);
                if (serverVehicleId == copy[index]) {
                    serverVehicleId = -1;
                }
            }
            final int confirm = clockSent + 1;
            final int token = generation;
            addTask(confirm, new Runnable() {
                @Override
                public void run() {
                    if (token != generation) {
                        return;
                    }
                    for (int index = 0; index < copy.length; index++) {
                        int removed = copy[index];
                        removeEntity(removed);
                        fireworks.remove(Integer.valueOf(removed));
                    }
                }
            });
        }
    }

    /**
     * @param sharedFlags entity flags byte, or null when this packet did not include index 0
     * @param fireworkAttached entity the rocket is shot at, -1 when that field is present but empty,
     *        null when the packet did not carry the field
     */
    public void onMetadata(Player player, int id, Byte sharedFlags, Integer fireworkAttached) {
        synchronized (lock) {
            ensureReady(player);
            if (isSelf(id)) {
                return;
            }
            Outgoing sent = outgoing.get(Integer.valueOf(id));
            final boolean hasFlags = sharedFlags != null;
            final boolean invisible = hasFlags && (sharedFlags.byteValue() & 0x20) != 0;
            if (sent != null && hasFlags) {
                sent.invisible = invisible;
            }
            final boolean knowFirework = sent != null && sent.firework;
            if (fireworkAttached != null) {
                if (sent == null) {
                    pendingAttach.put(Integer.valueOf(id), fireworkAttached);
                }
                else if (sent.firework && selfId != -1 && fireworkAttached.intValue() == selfId) {
                    sent.boosting = true;
                }
                else if (sent.firework) {
                    sent.boosting = false;
                }
            }
            final boolean boost = fireworkAttached != null && selfId != -1 && fireworkAttached.intValue() == selfId;
            final boolean detach = fireworkAttached != null && !boost;
            final int token = generation;
            final int boostOn = clockSent + 1;
            if (!hasFlags && fireworkAttached == null) {
                return;
            }
            addTask(clockSent, new Runnable() {
                @Override
                public void run() {
                    if (token != generation) {
                        return;
                    }
                    ClientEntity entity = entities.get(Integer.valueOf(id));
                    if (entity != null && hasFlags) {
                        entity.setInvisible(invisible);
                    }
                    boolean firework = knowFirework || (entity != null && entity.isFirework());
                    if (!firework || fireworkAttached == null || boost) {
                        return;
                    }
                    if (detach) {
                        fireworks.remove(Integer.valueOf(id));
                        if (entity != null) {
                            entity.setBoosting(false);
                        }
                    }
                }
            });
            if (boost && sent != null) {
                bracketPing = true;
                addTask(boostOn, new Runnable() {
                    @Override
                    public void run() {
                        if (token != generation) {
                            return;
                        }
                        ClientEntity entity = entities.get(Integer.valueOf(id));
                        boolean firework = knowFirework || (entity != null && entity.isFirework());
                        if (!firework) {
                            return;
                        }
                        queueBoost(id, entity);
                    }
                });
            }
        }
    }

    /**
     * True once, after a rocket-attach packet. The caller writes a ping after that packet
     * so the client cannot tick the rocket before answering.
     */
    public boolean consumeBracketPing() {
        synchronized (lock) {
            boolean pending = bracketPing;
            bracketPing = false;
            return pending;
        }
    }

    /** Ping that follows the packet which just completed a rocket attach. */
    public void bracketPing(Player player) {
        synchronized (lock) {
            sendClock(player);
        }
    }

    public void onStatus(Player player, int id, byte status) {
        if (status != 3) {
            return;
        }
        synchronized (lock) {
            ensureReady(player);
            if (isSelf(id)) {
                return;
            }
            Outgoing sent = outgoing.get(Integer.valueOf(id));
            if (sent != null) {
                sent.dead = true;
            }
            final int token = generation;
            addTask(clockSent, new Runnable() {
                @Override
                public void run() {
                    if (token != generation) {
                        return;
                    }
                    ClientEntity entity = entities.get(Integer.valueOf(id));
                    if (entity != null) {
                        entity.setDead(true);
                    }
                    fireworks.remove(Integer.valueOf(id));
                }
            });
        }
    }

    public void onMount(Player player, int vehicle, int[] passengers) {
        synchronized (lock) {
            ensureReady(player);
            final int[] riding = passengers == null ? new int[0] : passengers.clone();
            boolean affectsPlayer = serverVehicleId == vehicle || contains(riding, selfId);
            if (affectsPlayer) {
                sendClock(player);
            }
            if (contains(riding, selfId)) {
                serverVehicleId = vehicle;
            }
            else if (serverVehicleId == vehicle) {
                serverVehicleId = -1;
            }
            final int token = generation;
            addTask(clockSent, new Runnable() {
                @Override
                public void run() {
                    if (token != generation) {
                        return;
                    }
                    applyMount(vehicle, riding);
                }
            });
        }
    }

    /**
     * 1.8 attach-entity. {@code vehicle} -1 dismounts the passenger.
     * Leash packets are not mounts and must not be passed here.
     */
    public void onLegacyAttach(Player player, int passenger, int vehicle) {
        synchronized (lock) {
            ensureReady(player);
            if (vehicle == -1) {
                ClientEntity rider = entities.get(Integer.valueOf(passenger));
                int current = rider == null ? serverVehicleId : rider.getVehicleId();
                if (passenger == selfId) {
                    current = serverVehicleId;
                }
                onMount(player, current, new int[0]);
                return;
            }
            onMount(player, vehicle, new int[] { passenger });
        }
    }

    public void captureAttack(int entityId) {
        synchronized (lock) {
            ClientEntity target = entities.get(entityId);
            long now = System.nanoTime();
            boolean ambiguous = attackTime != 0 && now - attackTime <= 500_000_000L;
            attackTarget = !ambiguous && realTickEnds > 0 && target != null && target.isConfirmed()
                    && target.hasPosition() && !target.isDead() && target.getVehicleId() < 0
                    ? target.copy() : null;
            if (attackTarget != null) {
                double[] dimensions = box(attackTarget);
                attackTarget.setSize(dimensions[0], dimensions[1]);
            }
            attackTime = now;
        }
    }

    public ClientEntity consumeAttack(int entityId, UUID uuid) {
        synchronized (lock) {
            ClientEntity target = attackTarget;
            attackTarget = null;
            long capturedAt = attackTime;
            attackTime = 0;
            return target != null && target.getId() == entityId && uuid.equals(target.getUniqueId())
                    && System.nanoTime() - capturedAt <= 500_000_000L ? target : null;
        }
    }

    public ClientEntity getEntity(int entityId) {
        synchronized (lock) {
            return snapshot(entityId);
        }
    }

    public List<ClientEntity> getEntities() {
        synchronized (lock) {
            List<ClientEntity> copy = new ArrayList<ClientEntity>(Math.max(entities.size(), outgoing.size()));
            HashSet<Integer> seen = new HashSet<Integer>();
            for (Integer id : entities.keySet()) {
                seen.add(id);
                ClientEntity snap = snapshot(id.intValue());
                if (snap != null) {
                    copy.add(snap);
                }
            }
            for (Integer id : outgoing.keySet()) {
                if (seen.add(id)) {
                    ClientEntity snap = snapshot(id.intValue());
                    if (snap != null) {
                        copy.add(snap);
                    }
                }
            }
            return copy;
        }
    }

    /** Vehicle the client has been told about, after the confirming transaction. -1 if none. */
    public int getVehicleId() {
        synchronized (lock) {
            return vehicleId;
        }
    }

    /** Vehicle from the latest mount packet, before the client has necessarily applied it. -1 if none. */
    public int getServerVehicleId() {
        synchronized (lock) {
            return serverVehicleId;
        }
    }

    public int getLastTransactionSent() {
        TransactionChannel clock = channel;
        return clock == null ? 0 : clock.getLastSent();
    }

    public int getLastTransactionReceived() {
        TransactionChannel clock = channel;
        return clock == null ? 0 : clock.getLastReceived();
    }

    /** Round trip of the latest answered transaction, or -1 if none has come back yet. */
    public long getTransactionPingMillis() {
        TransactionChannel clock = channel;
        return clock == null ? -1L : clock.getPingMillis();
    }

    /**
     * Firework rockets whose boost applies to this move.
     * A rocket ticks after the player, so a new attach waits one move.
     * The rocket is dropped as soon as the client confirms the explode packet.
     * That confirmation can pass the last boosted position, so the glide check
     * also tries the previous count for the one move where the count falls.
     */
    //TODO: 1.16.5 and older still false-flag the first boosted move.
    public int getBoostingFireworkCount() {
        synchronized (lock) {
            int count = 0;
            for (Map.Entry<Integer, Integer> entry : fireworks.entrySet()) {
                int when = entry.getValue().intValue();
                if (when > 0) {
                    entry.setValue(Integer.valueOf(0));
                }
                else {
                    count++;
                }
            }
            return count;
        }
    }

    /**
     * Confirmed hard entities whose client hitbox meets the given box.
     * The box center and its top are the player feet of one Bukkit move location.
     * A queued sample tagged with that packet is the boat the client ticked with
     * that move. Ground is collected before the check selects its push sample,
     * so this looks the queue up itself. Without a sample, the captured push
     * position is used, then the position the client is drawing.
     * {@link ClientEntity#getWidth()} and {@link ClientEntity#getHeight()} are that type's standing box.
     * The list is a snapshot.
     */
    public List<ClientEntity> nearbyHardEntities(double minX, double minY, double minZ, double maxX, double maxY, double maxZ) {
        List<ClientEntity> found = new ArrayList<ClientEntity>();
        synchronized (lock) {
            PushSample sample = sampleAt((minX + maxX) * 0.5D, maxY, (minZ + maxZ) * 0.5D);
            for (ClientEntity entity : entities.values()) {
                if (entity.isDead() || !entity.isConfirmed() || !entity.hasPosition() || !isHardEntity(typeKey(entity.getTypeName()))) {
                    continue;
                }
                double[] sized = box(entity);
                double half = sized[0] * 0.5D;
                double[] at = hardAt(entity, sample);
                double x = at[0];
                double y = at[1];
                double z = at[2];
                if (x + half <= minX || x - half >= maxX || y + sized[1] <= minY || y >= maxY || z + half <= minZ || z - half >= maxZ) {
                    continue;
                }
                ClientEntity copy = entity.copy();
                copy.setPosition(x, y, z);
                copy.setSize(sized[0], sized[1]);
                found.add(copy);
            }
        }
        return found;
    }

    /**
     * Sample saved for the position packet at these feet.
     * The queue still holds this move, because ground runs before the check takes the sample.
     * The previous move's sample is the one already taken.
     */
    private PushSample sampleAt(double x, double y, double z) {
        PushSample chosen = null;
        for (PushSample sample : pushQueue) {
            if (Math.abs(sample.x - x) <= PUSH_SAMPLE_MATCH
                    && Math.abs(sample.y - y) <= PUSH_SAMPLE_MATCH
                    && Math.abs(sample.z - z) <= PUSH_SAMPLE_MATCH) {
                chosen = sample;
            }
        }
        if (chosen != null) {
            return chosen;
        }
        if (pushSample != null
                && Math.abs(pushSample.x - x) <= PUSH_SAMPLE_MATCH
                && Math.abs(pushSample.y - y) <= PUSH_SAMPLE_MATCH
                && Math.abs(pushSample.z - z) <= PUSH_SAMPLE_MATCH) {
            return pushSample;
        }
        return null;
    }

    /**
     * Where the client seats this passenger on a boat.
     * {@code AbstractBoat} places the rider at the boat plus a rotated attachment, and a pig's
     * vehicle attachment is its feet, so nothing is subtracted. Two animals sit at {@code +0.4}
     * and {@code -0.4} along the boat.
     */
    private double[] boatSeat(ClientEntity passenger, PushSample sample) {
        int riding = passenger.getVehicleId();
        if (riding == -1) {
            return null;
        }
        ClientEntity boat = entities.get(Integer.valueOf(riding));
        if (boat == null || boat.isDead() || !boat.hasPosition() || !isBoat(typeKey(boat.getTypeName()))) {
            return null;
        }
        int[] riders = boat.getPassengers();
        int index = -1;
        for (int i = 0; i < riders.length; i++) {
            if (riders[i] == passenger.getId()) {
                index = i;
                break;
            }
        }
        if (index < 0) {
            return null;
        }
        String boatKey = typeKey(boat.getTypeName());
        double along = seatAlong(boatKey, typeKey(passenger.getTypeName()), index, riders.length);
        double[] at = hardAt(boat, sample);
        double yaw = Math.toRadians(boat.getYaw());
        // Vec3(0, rideHeight, along).yRot(-yaw): x = -along*sin(yaw), z = along*cos(yaw).
        return new double[] {
            at[0] - along * Math.sin(yaw),
            at[1] + rideHeight(boatKey),
            at[2] + along * Math.cos(yaw)
        };
    }

    /** Z offset in boat space, before the boat's yaw is applied. */
    private static double seatAlong(String boatKey, String passengerKey, int index, int count) {
        double along = boatKey.indexOf("CHEST") >= 0 ? 0.15D : 0.0D;
        if (count > 1) {
            along = index == 0 ? 0.2D : -0.6D;
            if (isAnimal(passengerKey)) {
                along += 0.2D;
            }
        }
        return along;
    }

    /** Boat and chest boat use height/3. A raft uses height * 0.8888889. Both are 0.5625 tall. */
    private static double rideHeight(String boatKey) {
        double height = 0.5625D;
        if (boatKey.indexOf("RAFT") >= 0) {
            return height * 0.8888889D;
        }
        return height / 3.0D;
    }

    /** {@code instanceof Animal}. A player in the other seat does not get the 0.2 shift. */
    private static boolean isAnimal(String key) {
        return "PIG".equals(key) || "COW".equals(key) || "MOOSHROOM".equals(key) || "SHEEP".equals(key)
                || "CHICKEN".equals(key) || "WOLF".equals(key) || "CAT".equals(key) || "OCELOT".equals(key)
                || "HORSE".equals(key) || "DONKEY".equals(key) || "MULE".equals(key) || "LLAMA".equals(key)
                || "TRADER_LLAMA".equals(key) || "SKELETON_HORSE".equals(key) || "ZOMBIE_HORSE".equals(key)
                || "CAMEL".equals(key) || "FOX".equals(key) || "RABBIT".equals(key) || "TURTLE".equals(key)
                || "PARROT".equals(key) || "BEE".equals(key) || "PANDA".equals(key) || "GOAT".equals(key)
                || "AXOLOTL".equals(key) || "FROG".equals(key) || "HOGLIN".equals(key) || "STRIDER".equals(key)
                || "SNIFFER".equals(key) || "ARMADILLO".equals(key) || "POLAR_BEAR".equals(key);
    }

    /**
     * 26.3+ sends the move after every entity has ticked, so a mob pushes from where the last tick-end
     * stepped it to. Older clients push from the point captured before that step.
     */
    private static boolean pushesFromSteppedPosition(Player player) {
        IPlayerData data = player == null ? null : DataManager.getPlayerDataSafe(player);
        ClientVersion version = data == null ? null : data.getClientVersion();
        return version != null && version.isAtLeast(ClientVersion.V_26_3);
    }

    /** Boat or shulker feet for this move's sample, else the captured push point, else the drawn position. */
    private static double[] hardAt(ClientEntity entity, PushSample sample) {
        if (sample != null) {
            double[] sampled = sample.at.get(Integer.valueOf(entity.getId()));
            if (sampled != null) {
                return sampled;
            }
        }
        if (entity.hasPushPosition()) {
            return new double[] { entity.getPushX(), entity.getPushY(), entity.getPushZ() };
        }
        return new double[] { entity.getX(), entity.getY(), entity.getZ() };
    }

    /**
     * Entities that push this player on the client, at the position the client is ticking.
     * A mob does this from its own tick: it finds players inside its box and calls {@code player.push(mob)}.
     * TODO: Half of the function was literally converting ClientEntity to Bukkit Entity for retrieving bounding box. Not optimal
     * TODO: Somewhere in old versions the player is pushed twice, and it pushes before the mob lerps. 1.16.5 still false-flags.
     */
    public List<Location> collidingLocations(Player player, double x, double y, double z, double playerWidth, double playerHeight, boolean log) {
        List<PushSpot> spots = new ArrayList<PushSpot>();
        final boolean stepped = pushesFromSteppedPosition(player);
        int mount;
        synchronized (lock) {
            mount = vehicleId != -1 ? vehicleId : serverVehicleId;
            for (ClientEntity entity : entities.values()) {
                if (!canPush(entity) || entity.getId() == selfId) {
                    continue;
                }
                int riding = entity.getVehicleId();
                if (mount != -1 && (entity.getId() == mount || riding == mount)) {
                    continue;
                }
                if (selfId != -1 && riding == selfId) {
                    continue;
                }
                PushSpot spot = new PushSpot();
                spot.id = entity.getId();
                spot.type = entity.getTypeName();
                spot.player = entity.getKind() == ClientEntity.Kind.PLAYER || "PLAYER".equals(typeKey(entity.getTypeName()));
                spot.boat = isBoat(typeKey(entity.getTypeName()));
                // A queued sample is the tick this move started on. The live capture is only
                // that tick when no later tick-end has stepped the tracker yet. On 26.3+ the
                // mob already pushed from the stepped position, which is the drawn one.
                double[] sampled = pushSample == null ? null : pushSample.at.get(Integer.valueOf(entity.getId()));
                if (pushSample != null && sampled == null) {
                    continue;
                }
                if (sampled != null) {
                    spot.x = sampled[0];
                    spot.y = sampled[1];
                    spot.z = sampled[2];
                }
                else if (entity.hasPushPosition() && !stepped) {
                    spot.x = entity.getPushX();
                    spot.y = entity.getPushY();
                    spot.z = entity.getPushZ();
                }
                else {
                    spot.x = entity.getX();
                    spot.y = entity.getY();
                    spot.z = entity.getZ();
                }
                // The packet leaves a boat passenger at the boat center. The client seats it
                // from the boat before that passenger pushes.
                double[] seat = boatSeat(entity, pushSample);
                if (seat != null) {
                    spot.x = seat[0];
                    spot.y = seat[1];
                    spot.z = seat[2];
                }
                spot.serverX = entity.getServerX();
                spot.serverY = entity.getServerY();
                spot.serverZ = entity.getServerZ();
                double[] sized = box(entity);
                spot.half = sized[0] * 0.5D;
                spot.height = sized[1];
                spots.add(spot);
            }
        }
        List<Location> locations = new ArrayList<Location>();
        if (spots.isEmpty() || player == null || player.getWorld() == null) {
            return locations;
        }
        double half = (playerWidth > 0.0D ? playerWidth : 0.6D) * 0.5D;
        double height = playerHeight > 0.0D ? playerHeight : 1.8D;
        double pMinX = x - half;
        double pMaxX = x + half;
        double pMinY = y;
        double pMaxY = y + height;
        double pMinZ = z - half;
        double pMaxZ = z + half;
        Map<Integer, Entity> nearby = nearbyById(player, log ? 2.0D : 0.25D);
        for (int index = 0; index < spots.size(); index++) {
            PushSpot spot = spots.get(index);
            Entity bukkit = nearby.get(Integer.valueOf(spot.id));
            double otherHalf = spot.half;
            double otherHeight = spot.height;
            double expandX = spot.boat ? 0.2D : 0.0D;
            double expandY = spot.boat ? -0.01D : 0.0D;
            if (bukkit != null) {
                try {
                    // Team, sleep, and spectator rules apply to players. A mob pushes even when Bukkit says it is not collidable.
                    if (spot.player && !CollisionUtil.exertsPushingForce(bukkit)) {
                        continue;
                    }
                    if (bukkit.getWidth() > 0.0D) {
                        otherHalf = bukkit.getWidth() * 0.5D;
                    }
                    if (bukkit.getHeight() > 0.0D) {
                        otherHeight = bukkit.getHeight();
                    }
                }
                catch (Throwable ignored) {}
            }
            // Boat.tick inflates its box by (0.2, -0.01, 0.2) before it pushes.
            boolean hit = spot.x + otherHalf + expandX > pMinX && spot.x - otherHalf - expandX < pMaxX
                    && spot.y + otherHeight + expandY > pMinY && spot.y - expandY < pMaxY
                    && spot.z + otherHalf + expandX > pMinZ && spot.z - otherHalf - expandX < pMaxZ;
            if (hit && spot.boat && pMinY > spot.y) {
                hit = false;
            }
            double dx = spot.x - x;
            double dz = spot.z - z;
            if (!hit && dx * dx + dz * dz > 4.0D) {
                continue;
            }
            if (hit) {
                locations.add(new Location(player.getWorld(), spot.x, spot.y, spot.z));
            }
        }
        return locations;
    }

    /** Confirmed firework rockets attached to this player, or 0 when the packet hook is off. */
    public static int boostingFireworks(Player player) {
        if (!fr.neatmonster.nocheatplus.checks.net.transaction.TransactionChannel.isHooked() || player == null) {
            return 0;
        }
        IPlayerData data = DataManager.getPlayerDataSafe(player);
        if (data == null) {
            return 0;
        }
        ClientEntityTracker tracker = data.getGenericInstance(ClientEntityTracker.class);
        return tracker == null ? 0 : tracker.getBoostingFireworkCount();
    }

    private ClientEntity snapshot(int entityId) {
        ClientEntity live = entities.get(Integer.valueOf(entityId));
        Outgoing sent = outgoing.get(Integer.valueOf(entityId));
        if (live == null && sent == null) {
            return null;
        }
        if (live == null) {
            ClientEntity pendingSpawn = new ClientEntity(entityId);
            pendingSpawn.spawn(sent.uuid, sent.kind, sent.typeName, sent.typeId,
                    sent.position.x, sent.position.y, sent.position.z, sent.positionKnown,
                    Float.valueOf(sent.yaw), Float.valueOf(sent.pitch), sent.dead, sent.invisible);
            return pendingSpawn;
        }
        ClientEntity copy = live.copy();
        if (sent != null && sent.positionKnown) {
            copy.rememberServer(sent.position.x, sent.position.y, sent.position.z);
        }
        return copy;
    }

    private void queueRelative(final int id, final long dx, final long dy, final long dz, final boolean hasPosition,
            final Float yaw, final Float pitch, final long[][] pathSteps, final boolean startImmediately) {
        final int token = generation;
        final int hung = clockSent;
        final Runnable task = new Runnable() {
            private boolean started;

            @Override
            public void run() {
                if (token != generation) {
                    return;
                }
                ClientEntity entity = entities.get(Integer.valueOf(id));
                if (entity == null) {
                    return;
                }
                if (started) {
                    entity.confirm(hung + 1);
                    return;
                }
                started = true;
                entity.beginRelative(dx, dy, dz, hasPosition, yaw, pitch, pathSteps, startImmediately);
            }
        };
        addTask(hung, task);
        addTask(hung + 1, task);
    }

    private void queueAbsolute(final int id, final double x, final double y, final double z,
            final Float yaw, final Float pitch, final boolean snap, final double[][] pathSteps, final boolean startImmediately) {
        final int token = generation;
        final int hung = clockSent;
        final Runnable task = new Runnable() {
            private boolean started;

            @Override
            public void run() {
                if (token != generation) {
                    return;
                }
                ClientEntity entity = entities.get(Integer.valueOf(id));
                if (entity == null) {
                    return;
                }
                if (started) {
                    entity.confirm(hung + 1);
                    return;
                }
                started = true;
                entity.beginAbsolute(x, y, z, yaw, pitch, snap, pathSteps, startImmediately);
            }
        };
        addTask(hung, task);
        addTask(hung + 1, task);
    }

    private void applyMount(int vehicle, int[] riding) {
        ClientEntity mount = entities.get(Integer.valueOf(vehicle));
        if (mount == null) {
            if (vehicleId == vehicle) {
                vehicleId = -1;
            }
            return;
        }
        int[] previous = mount.getPassengers();
        for (int index = 0; index < previous.length; index++) {
            ClientEntity passenger = entities.get(Integer.valueOf(previous[index]));
            if (passenger != null && passenger.getVehicleId() == vehicle) {
                passenger.setVehicleId(-1);
            }
        }
        mount.setPassengers(riding);
        boolean selfRiding = false;
        for (int index = 0; index < riding.length; index++) {
            ClientEntity passenger = entities.get(Integer.valueOf(riding[index]));
            if (passenger != null) {
                passenger.setVehicleId(vehicle);
            }
            if (riding[index] == selfId) {
                selfRiding = true;
            }
        }
        if (selfRiding) {
            vehicleId = vehicle;
        }
        else if (vehicleId == vehicle) {
            vehicleId = -1;
        }
    }

    private void removeEntity(int id) {
        ClientEntity removed = entities.remove(Integer.valueOf(id));
        if (removed != null) {
            int[] riding = removed.getPassengers();
            for (int index = 0; index < riding.length; index++) {
                ClientEntity passenger = entities.get(Integer.valueOf(riding[index]));
                if (passenger != null && passenger.getVehicleId() == id) {
                    passenger.setVehicleId(-1);
                }
            }
            if (removed.getVehicleId() != -1) {
                ClientEntity mount = entities.get(Integer.valueOf(removed.getVehicleId()));
                if (mount != null) {
                    mount.setPassengers(without(mount.getPassengers(), id));
                }
            }
        }
        if (vehicleId == id) {
            vehicleId = -1;
        }
        for (ClientEntity entity : entities.values()) {
            if (entity.getVehicleId() == id) {
                entity.setVehicleId(-1);
            }
        }
    }

    private void ensureReady(Player player) {
        if (!active) {
            active = true;
            try {
                selfId = player.getEntityId();
            }
            catch (Throwable ignored) {
                selfId = -1;
            }
        }
        channel(player);
        if (clockSent == 0) {
            sendClock(player);
        }
    }

    private void sendClock(Player player) {
        if (!active) {
            return;
        }
        TransactionChannel clock = channel(player);
        if (clock == null) {
            return;
        }
        int sequence = clock.send(player);
        if (sequence > 0) {
            clockSent = sequence;
            destroyedSincePing.clear();
        }
    }

    private void addTask(int transaction, final Runnable runnable) {
        if (runnable == null) {
            return;
        }
        if (transaction <= 0) {
            try {
                runnable.run();
            }
            catch (Throwable throwable) {
                logTask(throwable);
            }
            return;
        }
        TransactionChannel clock = channel;
        if (clock == null) {
            try {
                runnable.run();
            }
            catch (Throwable throwable) {
                logTask(throwable);
            }
            return;
        }
        clock.addTask(transaction, new Runnable() {
            @Override
            public void run() {
                synchronized (lock) {
                    try {
                        runnable.run();
                    }
                    catch (Throwable throwable) {
                        logTask(throwable);
                    }
                }
            }
        });
    }

    private TransactionChannel channel(Player player) {
        if (channel != null) {
            return channel;
        }
        if (player == null) {
            return null;
        }
        IPlayerData data = DataManager.getPlayerDataSafe(player);
        if (data == null) {
            return null;
        }
        channel = data.getGenericInstance(TransactionChannel.class);
        return channel;
    }

    private void resetEntities() {
        generation++;
        attackTarget = null;
        attackTime = 0;
        entities.clear();
        outgoing.clear();
        pendingAttach.clear();
        destroyedSincePing.clear();
        fireworks.clear();
        pushQueue.clear();
        pushSample = null;
        positionSinceTickEnd = false;
        bracketPing = false;
        vehicleId = -1;
        serverVehicleId = -1;
        clockSent = 0;
    }

    private static void logTask(Throwable throwable) {
        if (!warned) {
            warned = true;
            StaticLog.logWarning("Entity tracker transaction task failed: " + throwable.getMessage());
        }
    }

    private boolean isSelf(int id) {
        return selfId != -1 && id == selfId;
    }

    private static boolean contains(int[] values, int id) {
        if (values == null || id == -1) {
            return false;
        }
        for (int index = 0; index < values.length; index++) {
            if (values[index] == id) {
                return true;
            }
        }
        return false;
    }

    private static int[] without(int[] values, int id) {
        if (values == null || values.length == 0) {
            return new int[0];
        }
        int count = 0;
        for (int index = 0; index < values.length; index++) {
            if (values[index] != id) {
                count++;
            }
        }
        int[] kept = new int[count];
        int cursor = 0;
        for (int index = 0; index < values.length; index++) {
            if (values[index] != id) {
                kept[cursor++] = values[index];
            }
        }
        return kept;
    }

    private void queueBoost(int id, ClientEntity entity) {
        Integer key = Integer.valueOf(id);
        if (entity != null) {
            entity.setBoosting(true);
        }
        Integer when = fireworks.get(key);
        if (when == null || when.intValue() != 0) {
            fireworks.put(key, Integer.valueOf(1));
        }
    }

    private static boolean canPush(ClientEntity entity) {
        if (entity.isDead() || !entity.isConfirmed() || !entity.hasPosition() || entity.isFirework()) {
            return false;
        }
        if (entity.getKind() == ClientEntity.Kind.PAINTING) {
            return false;
        }
        String key = typeKey(entity.getTypeName());
        if (entity.getKind() == ClientEntity.Kind.PLAYER || "PLAYER".equals(key)) {
            return true;
        }
        if (neverPushesPlayer(key)) {
            return false;
        }
        // 1.19+ sends every mob through SPAWN_ENTITY, so the kind is often OBJECT. The type name is what matters.
        return entity.getKind() == ClientEntity.Kind.LIVING || isBoat(key) || key.length() > 0;
    }
    
    public static boolean isHardEntity(String key) {
        return isBoat(key) || "SHULKER".equals(key) || "HAPPY_GHAST".equals(key);
    }

    private static boolean isBoat(String key) {
        return key.indexOf("BOAT") >= 0 || key.indexOf("RAFT") >= 0;
    }

    /** Mobs whose client tick does not call {@code player.push(this)}. */
    private static boolean neverPushesPlayer(String key) {
        if (key.length() == 0) {
            return false;
        }
        if ("PARROT".equals(key) || "BAT".equals(key) || "ENDER_DRAGON".equals(key)) {
            return true;
        }
        return nonPushable(key) && !isBoat(key);
    }

    private static boolean nonPushable(String key) {
        return key.indexOf("ARMOR_STAND") >= 0
                || key.indexOf("MINECART") >= 0
                || key.indexOf("BOAT") >= 0
                || key.indexOf("FIREWORK") >= 0
                || key.indexOf("ITEM") >= 0
                || key.indexOf("PAINTING") >= 0
                || key.indexOf("EXPERIENCE") >= 0
                || key.indexOf("ARROW") >= 0
                || key.indexOf("TRIDENT") >= 0
                || key.indexOf("SNOWBALL") >= 0
                || key.indexOf("FIREBALL") >= 0
                || key.indexOf("SHULKER_BULLET") >= 0
                || key.indexOf("FISHING") >= 0
                || key.indexOf("POTION") >= 0
                || key.indexOf("PEARL") >= 0
                || key.indexOf("EGG") >= 0
                || key.indexOf("CRYSTAL") >= 0
                || key.indexOf("FALLING") >= 0
                || key.indexOf("TNT") >= 0
                || key.indexOf("AREA_EFFECT") >= 0
                || key.indexOf("EVOKER_FANG") >= 0
                || key.indexOf("LLAMA_SPIT") >= 0
                || key.indexOf("DISPLAY") >= 0
                || key.indexOf("INTERACTION") >= 0
                || key.indexOf("MARKER") >= 0
                || key.indexOf("LEASH") >= 0
                || key.indexOf("EYE_OF_ENDER") >= 0
                || key.indexOf("WIND_CHARGE") >= 0
                || key.indexOf("WITHER_SKULL") >= 0;
    }

    /** width, height. Feet are the tracked position. */
    private static double[] box(ClientEntity entity) {
        if (entity.getKind() == ClientEntity.Kind.PLAYER) {
            return new double[] { 0.6D, 1.8D };
        }
        String key = typeKey(entity.getTypeName());
        if ("PIG".equals(key) || "COW".equals(key) || "MOOSHROOM".equals(key)) {
            return new double[] { 0.9D, "PIG".equals(key) ? 0.9D : 1.4D };
        }
        if ("SHEEP".equals(key)) {
            return new double[] { 0.9D, 1.3D };
        }
        if ("CHICKEN".equals(key)) {
            return new double[] { 0.4D, 0.7D };
        }
        if ("WOLF".equals(key)) {
            return new double[] { 0.6D, 0.85D };
        }
        if (isBoat(key)) {
            return new double[] { 1.375D, 0.5625D };
        }
        if ("SHULKER".equals(key)) {
            return new double[] { 1.0D, 1.0D };
        }
        if ("SLIME".equals(key) || "MAGMA_CUBE".equals(key)) {
            return new double[] { 2.04D, 2.04D };
        }
        if ("GHAST".equals(key) || "HAPPY_GHAST".equals(key)) {
            return new double[] { 4.0D, 4.0D };
        }
        if ("IRON_GOLEM".equals(key)) {
            return new double[] { 1.4D, 2.7D };
        }
        if ("RAVAGER".equals(key)) {
            return new double[] { 1.95D, 2.2D };
        }
        if ("WARDEN".equals(key)) {
            return new double[] { 0.9D, 2.9D };
        }
        if ("ENDER_DRAGON".equals(key)) {
            return new double[] { 16.0D, 8.0D };
        }
        if ("GIANT".equals(key)) {
            return new double[] { 6.0D, 12.0D };
        }
        if ("HOGLIN".equals(key) || "ZOGLIN".equals(key) || "POLAR_BEAR".equals(key)) {
            return new double[] { 1.4D, 1.4D };
        }
        if ("CAMEL".equals(key)) {
            return new double[] { 1.7D, 2.375D };
        }
        if ("SNIFFER".equals(key)) {
            return new double[] { 1.9D, 1.75D };
        }
        if ("SPIDER".equals(key) || "CAVE_SPIDER".equals(key)) {
            return new double[] { 1.4D, 0.9D };
        }
        if ("ENDERMAN".equals(key)) {
            return new double[] { 0.6D, 2.9D };
        }
        if ("WITHER".equals(key)) {
            return new double[] { 0.9D, 3.5D };
        }
        if (key.indexOf("HORSE") >= 0 || "DONKEY".equals(key) || "MULE".equals(key)) {
            return new double[] { 1.3965D, 1.6D };
        }
        return new double[] { 0.6D, 1.95D };
    }

    private static String typeKey(String typeName) {
        if (typeName == null || typeName.length() == 0) {
            return "";
        }
        int colon = typeName.lastIndexOf(':');
        String key = colon >= 0 ? typeName.substring(colon + 1) : typeName;
        return key.toUpperCase(Locale.ENGLISH);
    }

    private static double clamp(double value, double min, double max) {
        if (value < min) {
            return min;
        }
        return value > max ? max : value;
    }

    /**
     * Bukkit grows the player box by this margin and returns entities whose box meets it.
     * A push only needs the boat's extra 0.2. Debug also names mobs within 2 blocks horizontally.
     */
    private static Map<Integer, Entity> nearbyById(Player player, double margin) {
        Map<Integer, Entity> found = new HashMap<Integer, Entity>();
        try {
            List<Entity> nearby = player.getNearbyEntities(margin, margin, margin);
            for (int index = 0; index < nearby.size(); index++) {
                Entity entity = nearby.get(index);
                if (entity != null) {
                    found.put(Integer.valueOf(entity.getEntityId()), entity);
                }
            }
        }
        catch (Throwable ignored) {}
        return found;
    }

    private static final class PushSpot {
        int id;
        String type;
        boolean player;
        boolean boat;
        double x;
        double y;
        double z;
        double serverX;
        double serverY;
        double serverZ;
        double half;
        double height;
    }

    private static final class Outgoing {
        final TrackedPosition position = new TrackedPosition();
        UUID uuid;
        ClientEntity.Kind kind = ClientEntity.Kind.OBJECT;
        String typeName;
        int typeId = -1;
        float yaw;
        float pitch;
        boolean positionKnown;
        boolean dead;
        boolean invisible;
        boolean firework;
        boolean boosting;
        int hung = Integer.MIN_VALUE;
    }

}
