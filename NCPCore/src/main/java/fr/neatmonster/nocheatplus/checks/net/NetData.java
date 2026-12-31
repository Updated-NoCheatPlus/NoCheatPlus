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
package fr.neatmonster.nocheatplus.checks.net;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedList;
import java.util.List;
import java.util.NavigableMap;
import java.util.TreeMap;
import java.util.Iterator;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantLock;

import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import fr.neatmonster.nocheatplus.checks.CheckType;
import fr.neatmonster.nocheatplus.checks.access.ACheckData;
import fr.neatmonster.nocheatplus.checks.moving.MovingConfig;
import fr.neatmonster.nocheatplus.checks.moving.MovingData;
import fr.neatmonster.nocheatplus.checks.net.model.DataPacketFlying;
import fr.neatmonster.nocheatplus.checks.net.model.DataPacketInput;
import fr.neatmonster.nocheatplus.checks.net.model.TeleportQueue;
import fr.neatmonster.nocheatplus.compat.BridgeMisc;
import fr.neatmonster.nocheatplus.compat.SchedulerHelper;
import fr.neatmonster.nocheatplus.components.debug.IDebugPlayer;
import fr.neatmonster.nocheatplus.logging.StaticLog;
import fr.neatmonster.nocheatplus.players.DataManager;
import fr.neatmonster.nocheatplus.players.IPlayerData;
import fr.neatmonster.nocheatplus.utilities.CheckUtils;
import fr.neatmonster.nocheatplus.utilities.ds.count.ActionFrequency;
import fr.neatmonster.nocheatplus.utilities.location.LocUtil;

/**
 * Data for net checks. Some data structures may not be thread-safe, intended
 * for thread-local use. Order of events should make use within packet handlers
 * safe.
 * 
 * @author asofold
 *
 */
public class NetData extends ACheckData {
    
    private static final long KEEP_ALIVE_REQUEST_MAX_AGE_MS = 30000L;
    private static final int KEEP_ALIVE_REQUEST_MAX_PENDING = 40;

    // Reentrant lock.
    private final Lock lock = new ReentrantLock();

    // AttackFrequency
    public ActionFrequency attackFrequencySeconds = new ActionFrequency(16, 500); //16 buckets each with 500ms duration = 8 seconds

    // FlyingFrequency
    /** All flying packets, use System.currentTimeMillis() for time. */
    public final ActionFrequency flyingFrequencyAll;

    // Moving
    public double movingVL = 0;

    // KeepAliveFrequency
    /**
     * Last 20 seconds keep alive packets counting. Use lastUpdate() for the
     * time of the last event. System.currentTimeMillis() is used.
     */
    public ActionFrequency keepAliveFreq = new ActionFrequency(20, 1000);
    public long keepAlivePacketId = 0L;
    public long keepAlivePreviousPacketId = 0L;
    public boolean keepAlivePacketIdAvailable = false;
    public boolean keepAlivePreviousPacketIdAvailable = false;
    public boolean keepAliveDuplicateId = false;
    // KeepAlive model: expected client replies should match a recent outgoing server keepalive id.
    private final LinkedList<KeepAliveRequest> keepAliveRequests = new LinkedList<KeepAliveRequest>();
    public boolean keepAliveOutgoingSeen = false;
    public boolean keepAliveExpectedResponse = false;
	
    // Wrong Turn
    public double wrongTurnVL = 0;
    
    // ToggleFrequency
    public double toggleFrequencyVL = 0;
    public ActionFrequency playerActionFreq;
    
    // Shared.
    /**
     * Last time some action was received (keep alive/flying/interaction). 
     */
    public long lastKeepAliveTime = 0L;

    /**
     * Detect teleport-ACK packets, consistency check to only use outgoing
     * position if there has been a PlayerTeleportEvent for it.
     */
    public final TeleportQueue teleportQueue = new TeleportQueue(); // TODO: Consider using one lock per data instance and pass here.

    /**
     * Store past flying packet locations for reference (lock for
     * synchronization). Mainly meant for access to flying packets from the
     * primary thread. Latest packet is first.
     */
    // TODO: Might extend to synchronize with moving events.
    private final LinkedList<DataPacketFlying.SprintStart> pendingSprintStarts = new LinkedList<>();
    private DataPacketFlying.SprintStart sprintStart;
    private boolean hasSprintCommand;
    private long sprintStartOverflowSequence;
    private long acceptedSprintAnchorSequence;

    private final ArrayDeque<DataPacketFlying> flyingQueue = new ArrayDeque<DataPacketFlying>();
    /** Latest client input, guarded by the flying queue lock. */
    private DataPacketInput latestInput;
    private DataPacketInput lastTickInput;
    /** Client-confirmed Jump Boost level, guarded by the flying queue lock. */
    private double levitationLevel = Double.NaN;
    private Boolean slowFalling;
    private final NavigableMap<Integer, Boolean> pendingSlowFalling = new TreeMap<>();
    private final NavigableMap<Integer, Double> pendingLevitationLevels = new TreeMap<>();
    /** Transaction confirming the latest server-side glide stop, 0 once the client has seen it. */
    private int glideStopTransaction;
    /** Flying sequence recorded when the client release packet arrived. Packets after this can be the riptide tick. */
    private long riptideAfterSequence;
    private boolean riptideReleaseNoted;
    /** Transaction sent when the server saw the riptide, 0 once the client has answered it. */
    private int riptideTransaction;
    /** The release is known and the applying position packet has not been stamped yet. */
    private boolean riptideAwaitingPacket;

    private double jumpAmplifier = Double.NaN;
    private final NavigableMap<Integer, Double> pendingJumpAmplifiers = new TreeMap<>();
    private List<Double> jumpAmplifierCandidates = Collections.emptyList();
    private final int flyingQueueMaxSize = 60; // Reduce eviction under lag spikes / main-thread stalls.
    /** The maximum of so far already returned sequence values, altered under lock. */
    private long maxSequence = 0;
    /**
     * Sequence cursor for the last flying packet that has been successfully
     * associated with a Bukkit PlayerMoveEvent (typically the packet matching the event "to").
     * <p>
     * Guarded by {@link #lock} to keep it consistent with queue snapshots.
     */
    private long lastMatchedMoveToSequence = 0;

    /** Overall packet frequency. */
    public final ActionFrequency packetFrequency;

    public NetData(final NetConfig config) {
        flyingFrequencyAll = new ActionFrequency(config.flyingFrequencySeconds, 1000L);
        if (config.packetFrequencySeconds <= 2) {
            packetFrequency = new ActionFrequency(config.packetFrequencySeconds * 3, 333);
        }
        else packetFrequency = new ActionFrequency(config.packetFrequencySeconds * 2, 500);
        playerActionFreq = new ActionFrequency(Math.max(1, config.toggleActionSeconds), 1000L);
    }

    public void onJoin(final Player player) {
        teleportQueue.clear();
        confirmJumpAmplifier(Double.NaN);
        resetLevitationLevel();
        resetRiptide();
        clearFlyingQueue(true);
        clearKeepAliveTracking();
    }

    public void onLeave(Player player) {
        teleportQueue.clear();
        confirmJumpAmplifier(Double.NaN);
        resetLevitationLevel();
        resetRiptide();
        clearFlyingQueue(true);
        clearKeepAliveTracking();
    }
    

    public void recordKeepAlivePacket(final long time, final boolean idAvailable, final long id) {
        keepAlivePreviousPacketId = keepAlivePacketId;
        keepAlivePreviousPacketIdAvailable = keepAlivePacketIdAvailable;
        keepAlivePacketIdAvailable = idAvailable;
        keepAlivePacketId = id;
        keepAliveDuplicateId = idAvailable && keepAlivePreviousPacketIdAvailable && id == keepAlivePreviousPacketId;
        keepAliveExpectedResponse = false;
        synchronized (keepAliveRequests) {
            pruneKeepAliveRequests(time);
            if (idAvailable) {
                final Iterator<KeepAliveRequest> iterator = keepAliveRequests.iterator();
                while (iterator.hasNext()) {
                    final KeepAliveRequest request = iterator.next();
                    if (request.id == id) {
                        keepAliveExpectedResponse = true;
                        iterator.remove();
                        break;
                    }
                }
            }
        }
    }

    public void recordOutgoingKeepAlivePacket(final long time, final boolean idAvailable, final long id) {
        keepAliveOutgoingSeen = true;
        synchronized (keepAliveRequests) {
            pruneKeepAliveRequests(time);
            if (idAvailable) {
                keepAliveRequests.addFirst(new KeepAliveRequest(time, id));
                while (keepAliveRequests.size() > KEEP_ALIVE_REQUEST_MAX_PENDING) {
                    keepAliveRequests.removeLast();
                }
            }
        }
    }

    private void pruneKeepAliveRequests(final long time) {
        while (!keepAliveRequests.isEmpty()
                && time - keepAliveRequests.getLast().time > KEEP_ALIVE_REQUEST_MAX_AGE_MS) {
            keepAliveRequests.removeLast();
        }
    }

    private void clearKeepAliveTracking() {
        synchronized (keepAliveRequests) {
            keepAliveRequests.clear();
        }
        keepAliveOutgoingSeen = false;
        keepAliveExpectedResponse = false;
    }
    
    private static final class KeepAliveRequest {
        private final long time;
        private final long id;

        private KeepAliveRequest(final long time, final long id) {
            this.time = time;
            this.id = id;
        }
    }
    
    /**
     * Safely request a set back from MovingData.
     * 
     * @param player
     * @param idp
     * @param plugin
     * @param checkType
     */
    public void requestSetBack(final Player player, final IDebugPlayer idp, final Plugin plugin, final CheckType checkType) {
        final IPlayerData pData = DataManager.getPlayerData(player);
        /** Last known location that has been registered by Bukkit. */
        final Location knownLocation = player.getLocation();
        final MovingData mData = pData.getGenericInstance(MovingData.class);
        Object task = null;
        // Folia compatibility: packet-level set backs must run on the player's owning region.
        task = SchedulerHelper.runSyncTaskForEntity(player, plugin, (arg) -> {
            /** Get the first set-back location that might be available */
            final Location newTo = mData.hasSetBack() ? mData.getSetBack(knownLocation) :
                                   mData.hasMorePacketsSetBack() ? mData.getMorePacketsSetBack() :
                                   // Shouldn't happen. If it does, the location is likely to be null
                                   knownLocation;
            // Unsafe position. Location hasn't been updated yet.  
            if (newTo == null) {
                StaticLog.logSevere("Could not retrieve a safe (set back) location for " + player.getName() + " on packet-level, kicking them due to crash potential.");
                CheckUtils.kickIllegalMove(player, pData.getGenericInstance(MovingConfig.class));
            } 
            else {
                // Mask player teleport as a set back.
                mData.prepareSetBack(newTo);
                SchedulerHelper.teleportEntity(player, LocUtil.clone(newTo), BridgeMisc.TELEPORT_CAUSE_CORRECTION_OF_POSITION);
                if (pData.isDebugActive(checkType)) {
                    idp.debug(player, "Packet set back tasked for player: " + player.getName() + " at :" + LocUtil.simpleFormat(newTo));
                }
            }
        }, null);
        if (!SchedulerHelper.isTaskScheduled(task)) {
            StaticLog.logWarning("Failed to schedule packet set back task for player: " + player.getName());
        }
        mData.resetTeleported(); // Cleanup, just in case.
    }

    /**
     * Add a packet to the queue (under lock). The sequence number of the packet
     * will be set here, according to a count maintained per-data.
     * 
     * @param packetData
     * @return If a packet has been removed due to exceeding maximum size.
     */
    public boolean addFlyingQueue(final DataPacketFlying packetData, final boolean initialSprinting) {
        boolean res = false;
        lock.lock();
        packetData.setSprintState(sprintStart, !hasSprintCommand && initialSprinting);
        packetData.setInput(latestInput);
        packetData.setPreviousTickShift(lastTickInput == null ? null : lastTickInput.shift);
        packetData.setLevitationLevel(levitationLevel);
        packetData.slowFalling = slowFalling;
        packetData.glideStopUnacked = glideStopTransaction != 0;
        packetData.setJumpAmplifier(jumpAmplifier, jumpAmplifierCandidates);
        packetData.setSequence(++maxSequence);
        flyingQueue.addFirst(packetData);
        stampRiptidePacket();
        if (flyingQueue.size() > flyingQueueMaxSize) {
            flyingQueue.removeLast();
            res = true;
        }
        lock.unlock();
        return res;
    }

    /** Record a change to the client input state. */
    public void recordInput(final DataPacketInput input) {
        lock.lock();
        try {
            latestInput = input;
        }
        finally {
            lock.unlock();
        }
    }

    public void finishInputTick() {
        lock.lock();
        try {
            lastTickInput = latestInput;
        }
        finally {
            lock.unlock();
        }
    }

    public void resetLevitationLevel() {
        lock.lock();
        try {
            levitationLevel = Double.NaN;
            pendingLevitationLevels.clear();
            slowFalling = null;
            pendingSlowFalling.clear();
        }
        finally {
            lock.unlock();
        }
    }

    public void queueSlowFalling(final int sequence, final boolean active) {
        lock.lock();
        try {
            pendingSlowFalling.put(sequence, active);
        }
        finally {
            lock.unlock();
        }
    }

    public void acknowledgeSlowFalling(final int sequence) {
        lock.lock();
        try {
            if (pendingSlowFalling.containsKey(sequence)) {
                slowFalling = pendingSlowFalling.get(sequence);
                pendingSlowFalling.headMap(sequence, true).clear();
            }
        }
        finally {
            lock.unlock();
        }
    }

    /**
     * The server stopped gliding. Packets already queued and packets arriving
     * before {@code sequence} is answered were sent by a client still gliding.
     */
    public void queueGlideStop(final int sequence) {
        lock.lock();
        try {
            glideStopTransaction = sequence;
            for (final DataPacketFlying packet : flyingQueue) {
                packet.glideStopUnacked = true;
            }
        }
        finally {
            lock.unlock();
        }
    }

    public void acknowledgeGlideStop(final int sequence) {
        lock.lock();
        try {
            if (glideStopTransaction == sequence) {
                glideStopTransaction = 0;
            }
        }
        finally {
            lock.unlock();
        }
    }

    public void resetRiptide() {
        lock.lock();
        try {
            riptideAfterSequence = 0;
            riptideReleaseNoted = false;
            riptideTransaction = 0;
            riptideAwaitingPacket = false;
        }
        finally {
            lock.unlock();
        }
    }

    /**
     * The client sent the release. Record the flying sequence so the tick that
     * applies riptide is the first position packet after this one.
     */
    public void noteTridentRelease() {
        lock.lock();
        try {
            if (!riptideReleaseNoted) {
                riptideAfterSequence = maxSequence;
                riptideReleaseNoted = true;
            }
            else if (maxSequence < riptideAfterSequence) {
                // The release packet was seen before a later riptide event recorded a newer sequence.
                riptideAfterSequence = maxSequence;
                if (riptideTransaction != 0 || riptideAwaitingPacket) {
                    clearRiptideStamps();
                    riptideAwaitingPacket = true;
                    stampRiptidePacket();
                }
            }
        }
        finally {
            lock.unlock();
        }
    }

    /**
     * Take the riptide stamp off the position packet that ended this move.
     * Bukkit split moves do not always pass that packet through.
     */
    public boolean consumeRiptideStamp(final double x, final double y, final double z) {
        lock.lock();
        try {
            for (final DataPacketFlying packet : flyingQueue) {
                if (packet.tridentRelease && packet.hasPos
                    && packet.getX() == x && packet.getY() == y && packet.getZ() == z) {
                    packet.tridentRelease = false;
                    return true;
                }
            }
            return false;
        }
        finally {
            lock.unlock();
        }
    }

    public boolean hasRiptideStamp() {
        lock.lock();
        try {
            for (final DataPacketFlying packet : flyingQueue) {
                if (packet.tridentRelease) {
                    return true;
                }
            }
            return false;
        }
        finally {
            lock.unlock();
        }
    }

    /** Caller holds {@link #lock}. */
    private void clearRiptideStamps() {
        for (final DataPacketFlying packet : flyingQueue) {
            packet.tridentRelease = false;
        }
    }

    /**
     * The server saw the riptide. Stamp the client tick once its packet is queued.
     * Packets already queued after the release are stamped now.
     */
    public void queueRiptide(final int sequence) {
        lock.lock();
        try {
            if (!riptideReleaseNoted) {
                riptideAfterSequence = maxSequence;
                riptideReleaseNoted = true;
            }
            riptideTransaction = sequence;
            riptideAwaitingPacket = true;
            stampRiptidePacket();
        }
        finally {
            lock.unlock();
        }
    }

    public void acknowledgeRiptide(final int sequence) {
        lock.lock();
        try {
            if (riptideTransaction != sequence) {
                return;
            }
            // The client applied riptide before it sent the release, so the tick
            // packet has arrived by the time this reply does.
            stampRiptidePacket();
            riptideTransaction = 0;
            riptideAwaitingPacket = false;
            riptideReleaseNoted = false;
        }
        finally {
            lock.unlock();
        }
    }

    /** Caller holds {@link #lock}. */
    private void stampRiptidePacket() {
        if (!riptideAwaitingPacket) {
            return;
        }
        DataPacketFlying chosen = null;
        for (final DataPacketFlying packet : flyingQueue) {
            if (packet.getSequence() <= riptideAfterSequence) {
                break;
            }
            if (packet.hasPos) {
                chosen = packet;
            }
        }
        if (chosen != null) {
            chosen.tridentRelease = true;
            riptideAwaitingPacket = false;
        }
    }

    public void queueLevitationLevel(final int sequence, final double level) {
        lock.lock();
        try {
            pendingLevitationLevels.put(sequence, level);
        }
        finally {
            lock.unlock();
        }
    }

    public void acknowledgeLevitationLevel(final int sequence) {
        lock.lock();
        try {
            final Double level = pendingLevitationLevels.get(sequence);
            if (level != null) {
                levitationLevel = level;
                pendingLevitationLevels.headMap(sequence, true).clear();
            }
        }
        finally {
            lock.unlock();
        }
    }

    public void confirmJumpAmplifier(final double amplifier) {
        lock.lock();
        try {
            jumpAmplifier = amplifier;
            pendingJumpAmplifiers.clear();
            jumpAmplifierCandidates = Collections.emptyList();
        }
        finally {
            lock.unlock();
        }
    }

    public void queueJumpAmplifier(final int sequence, final double amplifier) {
        lock.lock();
        try {
            pendingJumpAmplifiers.put(sequence, amplifier);
            updateJumpAmplifierCandidates();
        }
        finally {
            lock.unlock();
        }
    }

    public void acknowledgeJumpAmplifier(final int sequence) {
        lock.lock();
        try {
            final Double amplifier = pendingJumpAmplifiers.get(sequence);
            if (amplifier != null) {
                jumpAmplifier = amplifier;
                pendingJumpAmplifiers.headMap(sequence, true).clear();
                updateJumpAmplifierCandidates();
            }
        }
        finally {
            lock.unlock();
        }
    }

    private void updateJumpAmplifierCandidates() {
        jumpAmplifierCandidates = pendingJumpAmplifiers.isEmpty() ? Collections.emptyList()
                : Collections.unmodifiableList(new ArrayList<>(pendingJumpAmplifiers.values()));
    }

    public void recordSprintCommand(final boolean starting) {
        lock.lock();
        try {
            hasSprintCommand = true;
            sprintStart = null;
            if (!starting) {
                return;
            }
            if (pendingSprintStarts.size() >= flyingQueueMaxSize) {
                pendingSprintStarts.clear();
                sprintStartOverflowSequence = Math.max(1, maxSequence);
            }
            if (sprintStartOverflowSequence != 0
                && (flyingQueue.isEmpty() || flyingQueue.getLast().getSequence() <= sprintStartOverflowSequence)) {
                return;
            }
            DataPacketFlying anchor = null;
            for (final DataPacketFlying packet : flyingQueue) {
                if (packet.hasPos) {
                    anchor = packet;
                    break;
                }
            }
            // Shift can be released in the same tick that sends START_SPRINTING.
            final boolean shiftReleased = (latestInput != null && !latestInput.shift)
                    || (lastTickInput != null && !lastTickInput.shift);
            sprintStart = new DataPacketFlying.SprintStart(anchor, maxSequence, shiftReleased);
            pendingSprintStarts.addLast(sprintStart);
        }
        finally {
            lock.unlock();
        }
    }

    public void recordAcceptedMove(final Location to) {
        lock.lock();
        try {
            acceptedSprintAnchorSequence = 0;
            if (to == null || lastMatchedMoveToSequence == 0) {
                return;
            }
            for (final DataPacketFlying packet : flyingQueue) {
                if (packet.getSequence() == lastMatchedMoveToSequence) {
                    if (packet.matchesBukkitEvent(to)) {
                        acceptedSprintAnchorSequence = packet.getSequence();
                    }
                    break;
                }
            }
        }
        finally {
            lock.unlock();
        }
    }

    private boolean matchesSprintAnchor(final DataPacketFlying.SprintStart start, final Location position) {
        // Paper can still expose the previous position after a move event.
        return start.matches(position) || start.sequence == acceptedSprintAnchorSequence;
    }

    public boolean hasSprintStartWithShiftReleased(final Location position) {
        lock.lock();
        try {
            final DataPacketFlying.SprintStart start = pendingSprintStarts.peekFirst();
            return start != null && start.shiftReleased && matchesSprintAnchor(start, position);
        }
        finally {
            lock.unlock();
        }
    }

    public void confirmSprintStart(final Location position, final boolean allowed) {
        lock.lock();
        try {
            final DataPacketFlying.SprintStart start = pendingSprintStarts.pollFirst();
            if (start == null) {
                return;
            }
            if (maxSequence - start.sequence > flyingQueueMaxSize
                || (start.hasPositionAnchor() && (flyingQueue.isEmpty() || start.sequence < flyingQueue.getLast().getSequence()))
                || !matchesSprintAnchor(start, position)) {
                pendingSprintStarts.clear();
                return;
            }
            // Keep later starts queued for their own callbacks when several commands share an anchor.
            if (!start.hasPositionAnchor() && !pendingSprintStarts.isEmpty()) {
                return;
            }
            for (final DataPacketFlying.SprintStart pending : pendingSprintStarts) {
                if (matchesSprintAnchor(pending, position)) {
                    return;
                }
            }
            if (allowed) {
                start.validate();
            }
        }
        finally {
            lock.unlock();
        }
    }

    /**
     * Clear movement history without discarding the client's held keys.
     */
    public void clearFlyingQueue() {
        clearFlyingQueue(false);
    }

    private void clearFlyingQueue(final boolean resetInput) {
        lock.lock();
        flyingQueue.clear();
        pendingSprintStarts.clear();
        sprintStart = null;
        hasSprintCommand = false;
        sprintStartOverflowSequence = 0;
        acceptedSprintAnchorSequence = 0;
        maxSequence = 0;
        lastMatchedMoveToSequence = 0;
        riptideAfterSequence = 0;
        riptideReleaseNoted = false;
        riptideTransaction = 0;
        riptideAwaitingPacket = false;
        if (resetInput) {
            latestInput = null;
            lastTickInput = null;
        }
        lock.unlock();
    }

    /**
     * Get the last matched move "to" sequence cursor (under lock).
     *
     * @return 0 if never set or after reset.
     */
    public long getLastMatchedMoveToSequence() {
        lock.lock();
        final long out = lastMatchedMoveToSequence;
        lock.unlock();
        return out;
    }

    /**
     * Update the last matched move "to" sequence cursor (under lock).
     * Only increases the value (monotonic), to stay safe on unusual control flow.
     *
     * @param sequence Sequence to set as "last matched to".
     */
    public void updateLastMatchedMoveToSequence(final long sequence) {
        if (sequence <= 0) {
            return;
        }
        lock.lock();
        if (sequence > lastMatchedMoveToSequence) {
            lastMatchedMoveToSequence = sequence;
        }
        lock.unlock();
    }
    /**
     * Copy the entire flying queue (under lock).
     * 
     * @return
     */
    public DataPacketFlying[] copyFlyingQueue() {
        lock.lock();
        /*
         * TODO: Add a method to synchronize with the current position at the
         * same time ? Packet inversion is acute on 1.11.2 (dig is processed
         * before flying).
         */
        final DataPacketFlying[] out = flyingQueue.toArray(new DataPacketFlying[flyingQueue.size()]);
        lock.unlock();
        return out;
    }

    /**
     * Fetch the latest packet (under lock).
     * 
     * @return
     */
    public DataPacketFlying getCurrentFlyingPacket() {
        lock.lock();
        final DataPacketFlying latest = flyingQueue.isEmpty() ? null : flyingQueue.getFirst();
        lock.unlock();
        return latest;
    }

    private static DataPacketFlying flyingAt(final ArrayDeque<DataPacketFlying> queue, final int index) {
        if (index < 0 || index >= queue.size()) {
            throw new IndexOutOfBoundsException(index);
        }
        int at = 0;
        for (final DataPacketFlying packet : queue) {
            if (at == index) {
                return packet;
            }
            at++;
        }
        throw new IndexOutOfBoundsException(index);
    }

    /**
     * Fetch a past packet in queue (under lock).
     * @param index 0 is current 1 is first past packet.
     * @return
     */
    public DataPacketFlying getPastFlyingPacketInQueue(final int index) {
        lock.lock();
        final DataPacketFlying packet = flyingQueue.isEmpty() ? null : flyingAt(flyingQueue, index);
        lock.unlock();
        return packet;
    }

    /**
     * (Not implementing the interface, to avoid confusion.)
     */
    public void handleSystemTimeRanBackwards() {
        final long now = System.currentTimeMillis();
        teleportQueue.clear(); // Can't handle timeouts. TODO: Might still keep.
        lastKeepAliveTime = Math.min(lastKeepAliveTime, now);
        // (Keep flyingQueue.)
        // (ActionFrequency can handle this.)
    }
}
