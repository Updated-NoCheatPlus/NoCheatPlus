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
package fr.neatmonster.nocheatplus.compat.bukkit;

import java.util.Map;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Waterlogged;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Player;

import fr.neatmonster.nocheatplus.checks.net.entity.ClientEntity;
import fr.neatmonster.nocheatplus.checks.net.entity.ClientEntityTracker;
import fr.neatmonster.nocheatplus.compat.SchedulerHelper;
import fr.neatmonster.nocheatplus.compat.bukkit.model.BukkitShapeModel;
import fr.neatmonster.nocheatplus.compat.versions.ClientVersion;
import fr.neatmonster.nocheatplus.players.IPlayerData;
import fr.neatmonster.nocheatplus.utilities.map.BlockFlags;
import fr.neatmonster.nocheatplus.utilities.map.MaterialUtil;
import fr.neatmonster.nocheatplus.utilities.moving.Magic;


/**
 * BlockCache for MCAccessBukkitModern.
 * 
 * @author asofold
 *
 */
public class BlockCacheBukkitModern extends BlockCacheBukkit {
    
    private Map<Material, BukkitShapeModel> shapeModels;
    
    public BlockCacheBukkitModern(Map<Material, BukkitShapeModel> shapeModels) {
        super(null);
        this.shapeModels = shapeModels;
    }
    
    public BlockCacheBukkitModern(World world) {
        super(world);
    }
    
    @Override
    public int fetchData(int x, int y, int z) {
        Material mat = getType(x, y, z);
        final BukkitShapeModel shapeModel = shapeModels.get(mat);
        if (shapeModel != null) {
            final int data = shapeModel.getFakeData(this, world, x, y, z);
            if (data != Integer.MAX_VALUE) {
                return data;
            }
        }
        return super.fetchData(x, y, z);
    }

    @Override
    public long fetchExtendedData(final int x, final int y, final int z) {
        if (world == null) {
            return 0L;
        }
        // Folia support: only query live Bukkit block data from the owning region thread.
        if (SchedulerHelper.isOwnedByCurrentRegion(world, x, z)) {
            return fetchWaterloggedFlags(x, y, z);
        }
        try {
            if (SchedulerHelper.isOwnedByCurrentRegion(new Location(world, x, y, z))) {
                return fetchWaterloggedFlags(x, y, z);
            }
        } catch (Throwable ignored) {
            // Keep the cache fallback conservative if the scheduler API is unavailable.
        }
        return 0L;
    }

    private long fetchWaterloggedFlags(final int x, final int y, final int z) {
        final IPlayerData pData = getPlayerData();
        if (pData != null && pData.getClientVersion().isLowerThan(ClientVersion.V_1_13)) {
            return 0L;
        }
        final BlockData data = world.getBlockAt(x, y, z).getBlockData();
        if (data instanceof Waterlogged && ((Waterlogged) data).isWaterlogged()) {
            return BlockFlags.F_WATER | BlockFlags.F_LIQUID | BlockFlags.F_WATERLOGGED;
        }
        return 0L;
    }
    
    @Override
    public double[] fetchBounds(int x, int y, int z) {
        // TODO: Fetch what's possible to fetch/guess (...).
        // TODO: Consider to store the last used block/stuff within BlockCacheBukkit already.
        Material mat = getType(x, y, z);
        final BukkitShapeModel shapeModel = shapeModels.get(mat);
        if (shapeModel == null) {
            return super.fetchBounds(x, y, z);
        }
        return shapeModel.getShape(this, world, x, y, z);
    }
    
    @Override
    public double[] fetchVisualBounds(int x, int y, int z) {
        Material mat = getType(x, y, z);
        final BukkitShapeModel shapeModel = shapeModels.get(mat);
        if (shapeModel == null) {
            return super.fetchVisualBounds(x, y, z);
        }
        return shapeModel.getVisualShape(this, world, x, y, z);
    }
    
    @Override
    public boolean isCollisionSameVisual(int x, int y, int z) {
        Material mat = getType(x, y, z);
        final BukkitShapeModel shapeModel = shapeModels.get(mat);
        if (shapeModel == null) {
            return super.isCollisionSameVisual(x, y, z);
        }
        return shapeModel.isCollisionSameVisual(this, world, x, y, z);
    }
    
    @Override
    public boolean standsOnEntity(final Entity entity, final double minX, final double minY, final double minZ, final double maxX, final double maxY, final double maxZ) {
        if (!SchedulerHelper.isOwnedByCurrentRegion(entity)) {
            return false;
        }
        try {
            if (entity instanceof Player) {
                final IPlayerData pData = getPlayerData();
                ClientEntityTracker pushTracker = pData.getGenericInstance(ClientEntityTracker.class);
                if (pushTracker != null) {
                    for (final ClientEntity vehicle : pushTracker.nearbyHardEntities(minX, minY, minZ, maxX, maxY, maxZ)) {
                        final double vehicleY = vehicle.getY() + vehicle.getHeight();
                        // maxY is the feet of the location being tested. The search box starts lower by yOnGround.
                        return vehicleY <= maxY + Magic.Y_ON_GROUND_DEFAULT;
                    }
                }
            }
            /*
            // TODO: Probably check vehicle ids too before doing this ?
            for (final Entity vehicle : entity.getNearbyEntities(0.1, 2.0, 0.1)) {
                if (!SchedulerHelper.isOwnedByCurrentRegion(vehicle)) {
                    continue;
                }
                final EntityType type = vehicle.getType();
                if (!MaterialUtil.isBoat(type) && type != EntityType.SHULKER) { //  && !(vehicle instanceof Minecart)) 
                    continue;
                }
                final double vehicleY = vehicle.getLocation(useLoc).getY() + vehicle.getHeight();
                useLoc.setWorld(null);
                // maxY is the feet of this move. One gravity tick drops them 0.0784, and a 0.1
                // margin still called that standing, so the next move was predicted as the first.
                return vehicleY <= maxY + 0.05;
            }
            */
        } catch (Throwable t) {
            // Ignore exceptions (Context: DisguiseCraft).
        }
        return false;
    }
}
