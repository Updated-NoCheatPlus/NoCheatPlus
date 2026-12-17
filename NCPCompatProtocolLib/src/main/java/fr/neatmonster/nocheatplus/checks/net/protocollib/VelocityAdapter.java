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
package fr.neatmonster.nocheatplus.checks.net.protocollib;

import java.util.Arrays;
import java.util.LinkedList;
import java.util.List;
import java.util.Optional;

import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.util.Vector;

import com.comphenix.protocol.PacketType;
import com.comphenix.protocol.PacketType.Protocol;
import com.comphenix.protocol.PacketType.Sender;
import com.comphenix.protocol.events.ListenerPriority;
import com.comphenix.protocol.events.PacketContainer;
import com.comphenix.protocol.events.PacketEvent;
import com.comphenix.protocol.reflect.StructureModifier;
import com.comphenix.protocol.wrappers.BukkitConverters;

import fr.neatmonster.nocheatplus.checks.CheckType;
import fr.neatmonster.nocheatplus.checks.moving.MovingConfig;
import fr.neatmonster.nocheatplus.checks.moving.MovingData;
import fr.neatmonster.nocheatplus.checks.moving.velocity.VelocityFlags;
import fr.neatmonster.nocheatplus.compat.versions.ClientVersion;
import fr.neatmonster.nocheatplus.players.DataManager;
import fr.neatmonster.nocheatplus.players.IPlayerData;
import fr.neatmonster.nocheatplus.utilities.moving.Magic;

/**
 * Adapter for handling velocity related packet
 */
public class VelocityAdapter extends BaseAdapter {
    /** 26.4+: explosion knockback, added to the current motion. Null before 26.4. */
    private static final PacketType ADD_ENTITY_MOTION = findAddEntityMotionType();

    private static PacketType findAddEntityMotionType() {
        try {
            return PacketType.fromClass(Class.forName("net.minecraft.network.protocol.game.ClientboundAddEntityMotionPacket"));
        }
        catch (Throwable t) {
            return ProtocolLibComponent.findPacketTypeByName(Protocol.PLAY, Sender.SERVER, "AddEntityMotion");
        }
    }

    private static PacketType[] initPacketTypes() {
        final List<PacketType> types = new LinkedList<PacketType>(Arrays.asList(PacketType.Play.Server.ENTITY_VELOCITY));
        if (ADD_ENTITY_MOTION != null) {
            // The explosion packet no longer carries the player knockback.
            types.add(ADD_ENTITY_MOTION);
        }
        else types.add(PacketType.Play.Server.EXPLOSION);
        return types.toArray(new PacketType[types.size()]);
    }

    public VelocityAdapter(Plugin plugin) {
        super(plugin, ListenerPriority.LOWEST, initPacketTypes());
    }

    @Override
    public void onPacketSending(final PacketEvent event) {
        handleOutgoingVelocityPacket(event);
    }
    
    private void handleOutgoingVelocityPacket(PacketEvent event) {
        try {
            if (event.isPlayerTemporary()) return;
        } 
        catch (NoSuchMethodError e) {
            if (event.getPlayer() == null) {
                counters.add(ProtocolLibComponent.idNullPlayer, 1);
                return;
            }
            if (DataManager.getPlayerDataSafe(event.getPlayer()) == null) {
                return;
            }
        }
        if (event.getPacketType() == PacketType.Play.Server.EXPLOSION) {
            handleExplosionPacket(event);
        } 
        else if (event.getPacketType().equals(ADD_ENTITY_MOTION)) {
            handleAddEntityMotionPacket(event);
        } 
        else {
            handleEntityVelocityPacket(event);
        }
    }

    private void handleAddEntityMotionPacket(PacketEvent event) {
        final Player player = event.getPlayer();
        final PacketContainer packet = event.getPacket();
        final Integer id = packet.getIntegers().readSafely(0);
        // Sent with the vehicle's id while riding; the passenger itself is not pushed.
        if (id == null || id != player.getEntityId()) return;
        final IPlayerData pData = DataManager.getPlayerData(player);
        if (!pData.isCheckActive(CheckType.MOVING, player)) return;
        Vector vec = packet.getVectors().readSafely(0);
        if (vec == null) return;
        vec = toClientPrecision(pData.getClientVersion(), vec);
        if (vec.getX() == 0.0 && vec.getY() == 0.0 && vec.getZ() == 0.0) return;
        final MovingData data = pData.getGenericInstance(MovingData.class);
        final MovingConfig cc = pData.getGenericInstance(MovingConfig.class);
        data.addVelocity(player, cc, vec.getX(), vec.getY(), vec.getZ(), VelocityFlags.ORIGIN_EXPLOSION | VelocityFlags.ADDITIVE);
    }

    private void handleEntityVelocityPacket(PacketEvent event) {
        final Player player = event.getPlayer();
        final PacketContainer packet = event.getPacket();
        final StructureModifier<Integer> ints = packet.getIntegers();
        Integer id = ints.readSafely(0);
        id = (id == null) ? -1 : id;
        final IPlayerData pData = DataManager.getPlayerData(player);
        if (id != player.getEntityId() || !pData.isCheckActive(CheckType.MOVING, player)) return;
        final MovingData data = pData.getGenericInstance(MovingData.class);
        final MovingConfig cc = pData.getGenericInstance(MovingConfig.class);
        Vector vec;
        if (ints.size() == 4) {
            vec = new Vector(ints.read(1) / 8000D, ints.read(2) / 8000D, ints.read(3) / 8000D);
        } else {
            vec = packet.getVectors().readSafely(0);
            if (vec == null) return;
        }
        final ClientVersion version = pData.getClientVersion();
        vec = toClientPrecision(version, vec);
        // The motion is set before aiStep, which drops a negligible vertical component.
        if (version != null && version != ClientVersion.UNKNOWN) {
            final double negligible = version.isAtLeast(ClientVersion.V_1_9) ? Magic.NEGLIGIBLE_SPEED_THRESHOLD : Magic.NEGLIGIBLE_SPEED_THRESHOLD_LEGACY;
            if (Math.abs(vec.getY()) < negligible) vec.setY(0.0);
        }
        data.addVelocity(player, cc, vec.getX(), vec.getY(), vec.getZ());
    }

    /** 1.21.9+ clients receive motion as LpVec3: 15 bits per axis, scaled by the ceiling of the largest component. */
    private static Vector toClientPrecision(final ClientVersion version, final Vector vec) {
        if (version == null || !version.isAtLeast(ClientVersion.V_1_21_9)) return vec;
        final double max = Math.max(Math.abs(vec.getX()), Math.max(Math.abs(vec.getY()), Math.abs(vec.getZ())));
        if (max < 3.051944088384301E-5) return new Vector();
        final double scale = Math.ceil(max);
        return new Vector(lpRoundTrip(vec.getX() / scale) * scale, lpRoundTrip(vec.getY() / scale) * scale, lpRoundTrip(vec.getZ() / scale) * scale);
    }

    private static double lpRoundTrip(final double value) {
        final long packed = Math.round((value * 0.5 + 0.5) * 32766.0);
        return Math.min(packed & 32767L, 32766L) * 2.0 / 32766.0 - 1.0;
    }

    private void handleExplosionPacket(PacketEvent event) {
        final Player player = event.getPlayer();
        final PacketContainer packet = event.getPacket();
        final StructureModifier<Float> floats = packet.getFloat();
        final IPlayerData pData = DataManager.getPlayerData(player);
        if (!pData.isCheckActive(CheckType.MOVING, player)) return;
        final MovingData data = pData.getGenericInstance(MovingData.class);
        final MovingConfig cc = pData.getGenericInstance(MovingConfig.class);

        if (floats.size() != 4) {
            Optional<Vector> read = packet.getOptionals(BukkitConverters.getVectorConverter()).read(0);
            if (read.isPresent()) {
                final Vector vec = read.get();
                data.addVelocity(player, cc, vec.getX(), vec.getY(), vec.getZ(), VelocityFlags.ORIGIN_EXPLOSION | VelocityFlags.ADDITIVE);
            }
            return;
        }

        //final Float strength = floats.read(0);

        final Float velX = floats.read(1);
        final Float velY = floats.read(2);
        final Float velZ = floats.read(3);
        if (Math.abs(velX) == 0.0 && Math.abs(velZ) == 0.0 && Math.abs(velY) == 0.0) return;
        // Process velocity.
        data.addVelocity(player, cc, velX, velY, velZ, VelocityFlags.ORIGIN_EXPLOSION | VelocityFlags.ADDITIVE);
    }
}