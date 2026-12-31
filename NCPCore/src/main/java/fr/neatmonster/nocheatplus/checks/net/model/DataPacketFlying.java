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
package fr.neatmonster.nocheatplus.checks.net.model;

import java.util.Collections;
import java.util.List;

import org.bukkit.Location;

public class DataPacketFlying extends DataLocation {

    public static final class SprintStart {
        public final long sequence;
        public final boolean shiftReleased;
        private final DataLocation anchor;
        private volatile boolean validated;

        public SprintStart(final DataPacketFlying packet, final long currentSequence, final boolean shiftReleased) {
            sequence = packet == null ? currentSequence : packet.getSequence();
            anchor = packet == null ? null : new DataLocation(packet.getX(), packet.getY(), packet.getZ(), 0, 0);
            this.shiftReleased = shiftReleased;
        }

        public boolean hasPositionAnchor() {
            return anchor != null;
        }

        public boolean matches(final Location position) {
            return anchor == null || anchor.isSameBukkitPos(position);
        }

        public void validate() {
            validated = true;
        }
    }

    private SprintStart sprintStart;
    private boolean sprinting;
    private DataPacketInput input;
    private Boolean previousTickShift;
    private boolean countedForMorePackets;
    private double levitationLevel = Double.NaN;
    public Boolean slowFalling;
    /** The server stopped gliding and the client had not confirmed it when this packet arrived. */
    public boolean glideStopUnacked;
    /** The client tick whose movement packet applied the riptide push. */
    public boolean tridentRelease;

    public double getLevitationLevel() {
        return levitationLevel;
    }

    public void setLevitationLevel(final double level) {
        levitationLevel = level;
    }

    private double jumpAmplifier = Double.NaN;

    private List<Double> jumpAmplifierCandidates = Collections.emptyList();

    public boolean markCountedForMorePackets() {
        if (countedForMorePackets) {
            return false;
        }
        countedForMorePackets = true;
        return true;
    }

    public void setJumpAmplifier(final double amplifier, final List<Double> candidates) {
        jumpAmplifier = amplifier;
        jumpAmplifierCandidates = candidates;
    }

    public List<Double> getJumpAmplifierCandidates() {
        return jumpAmplifierCandidates;
    }

    /** Effect level, zero for no effect or NaN if unknown. */
    public double getJumpAmplifier() {
        return jumpAmplifier;
    }

    public void setInput(final DataPacketInput input) {
        this.input = input;
    }

    public DataPacketInput getInput() {
        return input;
    }

    public Boolean getPreviousTickShift() {
        return previousTickShift;
    }

    public void setPreviousTickShift(final Boolean previousTickShift) {
        this.previousTickShift = previousTickShift;
    }

    public void setSprintState(final SprintStart start, final boolean sprinting) {
        sprintStart = start;
        this.sprinting = sprinting;
    }

    public boolean isSprinting() {
        return sprintStart == null ? sprinting : sprintStart.validated;
    }

    /**
     * Simplified packet content type.
     * @author asofold
     *
     */
    public enum PACKET_CONTENT {
        /** Neither position nor look, only ground. */
        GROUND_ONLY,
        /** Position and ground. */
        POS,
        /** Look and ground. */
        LOOK,
        /** Position, look and ground. */
        POS_LOOK;
    }

    // TODO: Use MAX_VALUE for not set doubles/floats?
    // TODO: Consider private + access methods.
    // TODO: Consider AlmostBoolean for fault tolerance ?
    // TODO: hashCode + equals.

    public final boolean onGround;
    public final boolean horizontalCollision;
    public final boolean hasPos;
    public final boolean hasLook;
    public final long time;
    private long sequence = 0;
    private boolean associatedWithBukkitEvent = false;

    public DataPacketFlying(boolean onGround, boolean horizontalCollision, long time) {
        super(0, 0, 0, 0, 0);
        this.onGround = onGround;
        this.horizontalCollision = horizontalCollision;
        hasPos = false;
        hasLook = false;
        this.time = time;
    }

    public DataPacketFlying(boolean onGround, boolean horizontalCollision, float yaw, float pitch, long time) {
        super(0, 0, 0, yaw, pitch);
        this.horizontalCollision = horizontalCollision;
        this.onGround = onGround;
        hasPos = false;
        hasLook = true;
        this.time = time;
    }

    public DataPacketFlying(boolean onGround, boolean horizontalCollision, double x, double y, double z, long time) {
        super(x, y, z, 0, 0);
        this.onGround = onGround;
        this.horizontalCollision = horizontalCollision;
        hasPos = true;
        hasLook = false;
        this.time = time;
    }

    public DataPacketFlying(boolean onGround, boolean horizontalCollision, double x, double y, double z, float yaw, float pitch, long time) {
        super(x, y, z, yaw, pitch);
        this.onGround = onGround;
        this.horizontalCollision = horizontalCollision;
        hasPos = true;
        hasLook = true;
        this.time = time;
    }

    /**
     * Test if this is the same location (coordinates + pitch + yaw) as the
     * other given data.
     * 
     * @param other
     * @return False if either packet is lacking hasPos or hasLook, or if any of
     *         x/y/z/pitch/yaw differ, true if all of those match.
     */
    public boolean containsSameLocation(final DataPacketFlying other) {
        return hasPos && other.hasPos && hasLook && other.hasLook && isSamePosAndLook(other);
    }

    /**
     * Test if this packet has pos and look and has the same coordinates and looking direction as the other one.
     * @param other
     * @return
     */
    public boolean containsSameLocation(final DataLocation other) {
        return hasPos && hasLook && isSamePosAndLook(other);
    }

    /**
     * Test if this packet has the same coordinates, disregarding the looking direction.
     * 
     * @param other
     * @return
     */
    public boolean isSamePos(final DataPacketFlying other) {
        return hasPos && other.hasPos && this.isSamePos(other);
    }

    /**
     * Quick test if position and look is contained and match.
     * 
     * @param x
     * @param y
     * @param z
     * @param yaw
     * @param pitch
     * @return
     */
    public boolean matches(final double x, final double y, final double z, final float yaw, final float pitch) {
        return hasPos && hasLook && isSamePosAndLook(x, y, z, yaw, pitch);
    }
    
    /**
     * Quick test for match between packet and bukkit event (coordinates only) and if the packet has position
     *
     * @param bukkitLoc
     * @return
     */
    public boolean matchesBukkitEvent(Location bukkitLoc) {
        return hasPos && isSameBukkitPos(bukkitLoc);
    }
    
    /**
     * Associate this packet with a Bukkit moving event.
     */
    public void setTracked() {
        this.associatedWithBukkitEvent = true;
    }
    
    /**
     * Whether this packet has been associated with a Bukkit moving event.
     *
     * @return If so.
     */
    public boolean isTracked() {
        return associatedWithBukkitEvent;
    }
    
    /**
     * Whether the packet hasn't been associated with a Bukkit moving event.
     * @return If so.
     */
    public boolean isUntracked() {
        return !associatedWithBukkitEvent;
    }
    
    /**
     * Get the sequence number. This may or may not be set, depending on
     * context.
     *
     * @return
     */
    public long getSequence() {
        return sequence;
    }
    
    public void setSequence(long sequence) {
        this.sequence = sequence;
    }
    
    public PACKET_CONTENT getSimplifiedContentType() {
        return hasPos ? (hasLook ? PACKET_CONTENT.POS_LOOK : PACKET_CONTENT.POS)
                : (hasLook ? PACKET_CONTENT.LOOK : PACKET_CONTENT.GROUND_ONLY);
    }

    @Override
    public String toString() {
        final StringBuilder builder = new StringBuilder(256);
        builder.append("Flying(ground=");
        builder.append(onGround);
        builder.append(",horcollide=");
        builder.append(horizontalCollision);
        if (hasPos) {
            builder.append(",x=");
            builder.append(getX());
            builder.append(",y=");
            builder.append(getY());
            builder.append(",z=");
            builder.append(getZ());
        }
        if (hasLook) {
            builder.append(",pitch=");
            builder.append(getPitch());
            builder.append(",yaw=");
            builder.append(getYaw());
        }
        // Skip time for now.
        builder.append(")");
        return builder.toString();
    }
}
