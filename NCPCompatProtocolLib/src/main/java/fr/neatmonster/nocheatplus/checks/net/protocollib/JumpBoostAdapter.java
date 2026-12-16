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

import org.bukkit.entity.Player;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.plugin.Plugin;

import com.comphenix.protocol.PacketType;
import com.comphenix.protocol.events.ListenerPriority;
import com.comphenix.protocol.events.PacketContainer;
import com.comphenix.protocol.events.PacketEvent;
import com.comphenix.protocol.events.PacketPostListener;

import fr.neatmonster.nocheatplus.checks.net.NetData;
import fr.neatmonster.nocheatplus.checks.net.transaction.TransactionChannel;
import fr.neatmonster.nocheatplus.compat.bukkit.BridgePotionEffect;
import fr.neatmonster.nocheatplus.players.DataManager;
import fr.neatmonster.nocheatplus.players.IPlayerData;

/** Track movement effects as they are confirmed by the client. */
public class JumpBoostAdapter extends BaseAdapter {

    public JumpBoostAdapter(final Plugin plugin) {
        super(plugin, ListenerPriority.MONITOR, PacketType.Play.Server.ENTITY_EFFECT,
                PacketType.Play.Server.REMOVE_ENTITY_EFFECT, PacketType.Play.Server.RESPAWN);
    }

    @Override
    public void onPacketSending(final PacketEvent event) {
        if (event.isCancelled() || event.isPlayerTemporary()) {
            return;
        }
        final Player player = event.getPlayer();
        final IPlayerData pData = DataManager.getPlayerDataSafe(player);
        if (pData == null) {
            return;
        }
        final PacketContainer packet = event.getPacket();
        final double amplifier;
        final boolean respawn = event.getPacketType() == PacketType.Play.Server.RESPAWN;
        final boolean levitation;
        final boolean slowFalling;
        if (respawn) {
            levitation = false;
            slowFalling = false;
            amplifier = Double.NaN;
        }
        else {
            final Integer entityId = packet.getIntegers().readSafely(0);
            final PotionEffectType effect = packet.getEffectTypes().readSafely(0);
            levitation = effect != null && effect.equals(BridgePotionEffect.LEVITATION);
            slowFalling = effect != null && effect.equals(BridgePotionEffect.SLOW_FALLING);
            if (entityId == null || entityId.intValue() != player.getEntityId()
                    || !levitation && !slowFalling && !BridgePotionEffect.JUMP_BOOST.equals(effect)) {
                return;
            }
            // In 26.3 the second integer in the update packet is the zero-based amplifier.
            final Integer level = event.getPacketType() == PacketType.Play.Server.ENTITY_EFFECT
                    ? packet.getIntegers().readSafely(1) : null;
            amplifier = event.getPacketType() == PacketType.Play.Server.REMOVE_ENTITY_EFFECT
                    ? 0.0 : level == null ? Double.NaN : level.intValue() + 1.0;
        }

        final NetData data = pData.getGenericInstance(NetData.class);
        final TransactionChannel channel = pData.getGenericInstance(TransactionChannel.class);
        event.getNetworkMarker().addPostListener(new PacketPostListener() {
            @Override
            public Plugin getPlugin() {
                return JumpBoostAdapter.this.getPlugin();
            }

            @Override
            public void onPostEvent(final PacketEvent sent) {
                final int sequence = channel.send(player);
                if (respawn) {
                    data.resetLevitationLevel();
                }
                if (slowFalling) {
                    if (sequence > 0) {
                        data.queueSlowFalling(sequence, event.getPacketType() == PacketType.Play.Server.ENTITY_EFFECT);
                        channel.addTask(sequence, () -> data.acknowledgeSlowFalling(sequence));
                    }
                    else {
                        data.resetLevitationLevel();
                    }
                }
                else if (levitation) {
                    if (sequence > 0) {
                        data.queueLevitationLevel(sequence, amplifier);
                        channel.addTask(sequence, () -> data.acknowledgeLevitationLevel(sequence));
                    }
                    else {
                        data.resetLevitationLevel();
                    }
                }
                else if (sequence > 0) {
                    data.queueJumpAmplifier(sequence, amplifier);
                    channel.addTask(sequence, () -> data.acknowledgeJumpAmplifier(sequence));
                }
                else {
                    data.confirmJumpAmplifier(Double.NaN);
                }
            }
        });
    }
}
