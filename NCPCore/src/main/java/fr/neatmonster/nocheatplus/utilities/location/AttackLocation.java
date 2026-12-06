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
package fr.neatmonster.nocheatplus.utilities.location;

import java.util.UUID;

import org.bukkit.Location;

import fr.neatmonster.nocheatplus.utilities.math.TrigUtil;

/**
 * A lightweight snapshot of an attack location and the attacker state at that
 * location.
 */
public class AttackLocation {
    /** X coordinate of the attacker. */
    public final double x;
    /** Y coordinate of the attacker. */
    public final double y;
    /** Z coordinate of the attacker. */
    public final double z;
    /** Yaw of the attacker. */
    public final float yaw;
    /** Time at which the snapshot was taken, in milliseconds. */
    public final long time;
    /** Unique identifier of the attacked entity. */
    public final UUID damagedId;
    /** Squared distance from the previous location, or zero when unavailable. */
    public final double distSqLast;
    /** Yaw difference from the previous location, or zero when unavailable. */
    public final double yawDiffLast;
    /** Time difference from the previous location, or zero when unavailable. */
    public final long timeDiff;
    /** Whether the damaged entity differs from the previous one. */
    public final boolean idDiffLast;

    /**
     * Creates an attack location snapshot.
     *
     * @param loc
     *            attacker location
     * @param damagedId
     *            unique identifier of the damaged entity
     * @param time
     *            snapshot time in milliseconds
     * @param lastLoc
     *            previous attack location, or {@code null}
     */
    public AttackLocation(final Location loc, final UUID damagedId, final long time,
                          final AttackLocation lastLoc) {
        x = loc.getX();
        y = loc.getY();
        z = loc.getZ();
        yaw = loc.getYaw();
        this.time = time;
        this.damagedId = damagedId;

        if (lastLoc != null) {
            distSqLast = TrigUtil.distanceSquared(x, y, z, lastLoc.x, lastLoc.y, lastLoc.z);
            yawDiffLast = TrigUtil.yawDiff(yaw, lastLoc.yaw);
            timeDiff = Math.max(0L, time - lastLoc.time);
            idDiffLast = !damagedId.equals(lastLoc.damagedId);
        } else {
            distSqLast = 0.0;
            yawDiffLast = 0.0;
            timeDiff = 0L;
            idDiffLast = true;
        }
    }
}
