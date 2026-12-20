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
package fr.neatmonster.nocheatplus.compat.bukkit.model;

import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.type.Scaffolding;

import fr.neatmonster.nocheatplus.checks.moving.MovingData;
import fr.neatmonster.nocheatplus.players.IPlayerData;
import fr.neatmonster.nocheatplus.utilities.map.BlockCache;

/**
 * Scaffolding shape model.
 */
public class BukkitScaffolding implements BukkitShapeModel {

    // Stable visual shape (top slab + four posts)
    private static final double[] STABLE_SHAPE = new double[] {
        // top slab: 0,14,0 -> 16,16,16
        0.0, 0.875, 0.0, 1.0, 1.0, 1.0,
        // post (0..2 x, 0..2 z)
        0.0, 0.0, 0.0, 0.125, 1.0, 0.125,
        // post (14..16 x, 0..2 z)
        0.875, 0.0, 0.0, 1.0, 1.0, 0.125,
        // post (0..2 x, 14..16 z)
        0.0, 0.0, 0.875, 0.125, 1.0, 1.0,
        // post (14..16 x, 14..16 z)
        0.875, 0.0, 0.875, 1.0, 1.0, 1.0
    };

    // Unstable visual shape includes a thin bottom plate plus the stable parts
    private static final double[] UNSTABLE_SHAPE = new double[] {
        // bottom full thin plate: 0,0,0 -> 16,2,16
        0.0, 0.0, 0.0, 1.0, 0.125, 1.0,
        // include the stable shape boxes as well
        0.0, 0.875, 0.0, 1.0, 1.0, 1.0,
        0.0, 0.0, 0.0, 0.125, 1.0, 0.125,
        0.875, 0.0, 0.0, 1.0, 1.0, 0.125,
        0.0, 0.0, 0.875, 0.125, 1.0, 1.0,
        0.875, 0.0, 0.875, 1.0, 1.0, 1.0
    };
    private static final double[] BOTTOM_PLATE = {0.0, 0.0, 0.0, 1.0, 0.125, 1.0};

    @Override
    public double[] getCollisionShape(BlockCache blockCache, World world, int x, int y, int z) {
        final Block block = world.getBlockAt(x, y, z);
        final BlockData data = block.getBlockData();
        if (!(data instanceof Scaffolding)) {
            return new double[] {0.0, 0.0, 0.0, 1.0, 1.0, 1.0};
        }
        final Scaffolding scaffolding = (Scaffolding) data;
        final boolean hasBottom = scaffolding.getDistance() != 0 && scaffolding.isBottom();
        final IPlayerData pData = blockCache.getPlayerData();
        if (pData == null) {
            return hasBottom ? UNSTABLE_SHAPE : STABLE_SHAPE;
        }

        final double moveStartY = blockCache.getMoveStartY();
        final boolean hasMoveContext = !Double.isNaN(moveStartY);
        final double feetY = hasMoveContext ? moveStartY : pData.getGenericInstance(MovingData.class).lastY;
        final boolean descending = hasMoveContext ? blockCache.isMoveDescending() : pData.isShiftKeyPressed();
        if (!descending && feetY > y + 1.0 - 1e-5) {
            return STABLE_SHAPE;
        }
        // Vanilla tests the top of the block below before enabling the lower plate.
        return hasBottom && feetY > y - 1e-5 ? BOTTOM_PLATE : null;
    }

    @Override
    public int getFakeData(BlockCache blockCache, World world, int x, int y, int z) {
        return 0;
    }

    @Override
    public double[] getHitBoxShape(BlockCache blockCache, World world, int x, int y, int z) {
        final Block block = world.getBlockAt(x, y, z);
        final BlockData data = block.getBlockData();
        if (data instanceof Scaffolding) {
            Scaffolding scaff = (Scaffolding) data;
            return (scaff.getDistance() != 0 && scaff.isBottom()) ? UNSTABLE_SHAPE : STABLE_SHAPE;
        }
        return null;
    }
    
    @Override
    public boolean isHitBoxSameAsCollisionBox(BlockCache blockCache, World world, int x, int y, int z) {
        return false;
    }
}
