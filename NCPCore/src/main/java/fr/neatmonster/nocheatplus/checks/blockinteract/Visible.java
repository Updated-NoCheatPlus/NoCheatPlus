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
package fr.neatmonster.nocheatplus.checks.blockinteract;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.bukkit.Location;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Player;
import org.bukkit.event.block.Action;
import org.bukkit.util.Vector;

import fr.neatmonster.nocheatplus.checks.Check;
import fr.neatmonster.nocheatplus.checks.CheckType;
import fr.neatmonster.nocheatplus.checks.ViolationData;
import fr.neatmonster.nocheatplus.checks.net.FlyingQueueHandle;
import fr.neatmonster.nocheatplus.compat.blocks.changetracker.BlockChangeTracker.Direction;
import fr.neatmonster.nocheatplus.players.IPlayerData;
import fr.neatmonster.nocheatplus.utilities.StringUtil;
import fr.neatmonster.nocheatplus.utilities.collision.Axis;
import fr.neatmonster.nocheatplus.utilities.collision.CollisionUtil;
import fr.neatmonster.nocheatplus.utilities.collision.Axis.RichAxisData;
import fr.neatmonster.nocheatplus.utilities.collision.tracing.axis.InteractAxisTracing;
import fr.neatmonster.nocheatplus.utilities.ds.map.BlockCoord;
import fr.neatmonster.nocheatplus.utilities.map.BlockCache;
import fr.neatmonster.nocheatplus.utilities.map.MapUtil;
import fr.neatmonster.nocheatplus.utilities.map.WrapBlockCache;
import fr.neatmonster.nocheatplus.utilities.math.TrigUtil;

public class Visible extends Check {
    
    private final WrapBlockCache wrapBlockCache;

    private final InteractAxisTracing rayTracing = new InteractAxisTracing();
    
    private final List<String> tags = new ArrayList<String>();

    /** For temporary use, no nested use, setWorld(null) after use, etc. */
    private final Location useLoc = new Location(null, 0, 0, 0);
    
    /**
     * Instantiates a new Visible check.
     */
    public Visible() {
        super(CheckType.BLOCKINTERACT_VISIBLE);
        wrapBlockCache = new WrapBlockCache();
        rayTracing.setMaxSteps(30);
    }
    
    /**
     * Checks a player.
     *
     * @param player
     * @param loc
     * @param eyeHeight
     * @param block
     * @param face
     * @param action
     * @param flyingHandle
     * @param data
     * @param cc
     * @param pData
     * @return
     */
    public boolean check(final Player player, final Location loc, final double eyeHeight, final Block block, 
                         final BlockFace face, final Action action, final FlyingQueueHandle flyingHandle,
                         final BlockInteractData data, final BlockInteractConfig cc, final IPlayerData pData) {
        // TODO: This check might make parts of interact/blockbreak/... + direction (+?) obsolete.
        // TODO: Might confine what to check for (left/right-click, target blocks depending on item in hand, container blocks).
        boolean collides;
        final int blockX = block.getX();
        final int blockY = block.getY();
        final int blockZ = block.getZ();
        final double eyeX = loc.getX();
        final double eyeY = loc.getY() + eyeHeight;
        final double eyeZ = loc.getZ();
        final boolean debug = pData.isDebugActive(type);

        tags.clear();
        if (TrigUtil.isSameBlock(blockX, blockY, blockZ, eyeX, eyeY, eyeZ)) {
            // Player is interacting with the block their head is in.
            // TODO: Should the reachable-face-check be done here too (if it is added at all)?
            collides = false;
        }
        else {
            // Ray-tracing.
            // Initialize.
            final BlockCache blockCache = this.wrapBlockCache.getBlockCache();
            blockCache.setAccess(loc.getWorld());
            blockCache.setPlayerData(pData);
            rayTracing.setBlockCache(blockCache);
            rayTracing.set(blockX, blockY, blockZ, eyeX, eyeY, eyeZ);
            rayTracing.loop();
            if (rayTracing.collides()) {
                collides = true;
                BlockCoord bc = new BlockCoord(blockX, blockY, blockZ);
                Vector direction = new Vector(eyeX - blockX, eyeY - blockY, eyeZ - blockZ).normalize();
                boolean canContinue;
                boolean mightEdgeInteraction = true;
                Set<BlockCoord> visited = new HashSet<BlockCoord>();
                RichAxisData axisData = new RichAxisData(Axis.NONE, Direction.NONE);
                axisData.targetX = blockX;
                axisData.targetY = blockY;
                axisData.targetZ = blockZ;
                axisData.hasTarget = true;
                if (Math.abs(face.getModX()) > 0) {
                    axisData.priority = Axis.X_AXIS; 
                }
                else if (Math.abs(face.getModY()) > 0) {
                    axisData.priority = Axis.Y_AXIS; 
                }
                else if (Math.abs(face.getModZ()) > 0) {
                    axisData.priority = Axis.Z_AXIS;
                }
                /**
                 * Origin version of updated Visible check, also implement for Fight.Visiable. 
                 * After lots of reports telling that randomly flagged with old one, this was made.
                 * Rather fixing look after interact packets, hidden micro-moves for in sight check.
                 * This just check with obstacles from player's eyes to the block they are interacting. Is it possible at all?
                 * Bedrock Edition compatible! Players playing on touch screen and interact blocks ~60 degree off from their look.
                 */
                do {
                    canContinue = false;
                    for (BlockCoord neighbor : MapUtil.getNeighborsInDirection(bc, direction, eyeX, eyeY, eyeZ, axisData)) {
                        if (CollisionUtil.canPassThrough(rayTracing, blockCache, bc, neighbor.getX(), neighbor.getY(), neighbor.getZ(), direction, eyeX, eyeY, eyeZ, eyeHeight, null, null, mightEdgeInteraction, axisData)
                            && CollisionUtil.correctDir(neighbor.getY(), blockY, Location.locToBlock(eyeY)) 
                            && !visited.contains(neighbor)) {
                            if (TrigUtil.isSameBlock(neighbor.getX(), neighbor.getY(), neighbor.getZ(), eyeX, eyeY, eyeZ)) {
                                if (CollisionUtil.eyeOutsideClosedBars(axisData, eyeX, eyeY, eyeZ)) {
                                    collides = true;
                                    canContinue = false;
                                    break;
                                }
                                collides = false;
                                break;
                            }
                            visited.add(neighbor);
                            rayTracing.set(neighbor.getX(), neighbor.getY(), neighbor.getZ(), eyeX, eyeY, eyeZ);
                            rayTracing.loop();
                            canContinue = true;
                            collides = rayTracing.collides();
                            if (!collides && CollisionUtil.eyeOutsideClosedBars(axisData, eyeX, eyeY, eyeZ)) {
                                collides = true;
                                canContinue = false;
                                break;
                            }
                            bc = new BlockCoord(neighbor.getX(), neighbor.getY(), neighbor.getZ());
                            direction = new Vector(eyeX - neighbor.getX(), eyeY - neighbor.getY(), eyeZ - neighbor.getZ()).normalize();
                            break;
                       }
                    }
                    mightEdgeInteraction = false;
                }
                while (collides && canContinue);
                if (collides) tags.add("raytracing");
            }
            else if (rayTracing.getStepsDone() > rayTracing.getMaxSteps()) {
                tags.add("raytracing_maxsteps");
                collides = true;
            }
            else {
                collides = false;
            }
            //Cleanup.
            useLoc.setWorld(null);
            rayTracing.cleanup();
            blockCache.cleanup();
        }

        // Actions ?
        boolean cancel = false;
        if (collides) {
            data.visibleVL += 1;
            final ViolationData vd = new ViolationData(this, player, data.visibleVL, 1, cc.visibleActions);
            //            if (data.debug || vd.needsParameters()) {
            //                // TODO: Consider adding the start/end/block-type information if debug is set.
            //                vd.setParameter(ParameterName.TAGS, StringUtil.join(tags, "+"));
            //            }
            if (executeActions(vd).willCancel()) {
                cancel = true;
            }
        }
        else {
            data.visibleVL *= 0.99;
            data.addPassedCheck(this.type);
            if (debug) {
                debug(player, "pitch=" + loc.getPitch() + ",yaw=" + loc.getYaw() + " tags=" + StringUtil.join(tags, "+"));
            }
        }
        return cancel;
    }
}