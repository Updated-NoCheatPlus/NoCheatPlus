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
package fr.neatmonster.nocheatplus.checks.combined;

import org.bukkit.Location;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Pose;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDamageEvent.DamageCause;
import org.bukkit.event.entity.EntityPoseChangeEvent;
import org.bukkit.event.entity.EntityToggleGlideEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerGameModeChangeEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.player.PlayerRiptideEvent;
import org.bukkit.event.player.PlayerToggleSneakEvent;
import org.bukkit.event.player.PlayerToggleSprintEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;

import fr.neatmonster.nocheatplus.NCPAPIProvider;
import fr.neatmonster.nocheatplus.checks.CheckListener;
import fr.neatmonster.nocheatplus.checks.CheckType;
import fr.neatmonster.nocheatplus.checks.net.NetData;
import fr.neatmonster.nocheatplus.checks.net.transaction.TransactionChannel;
import fr.neatmonster.nocheatplus.checks.moving.MovingConfig;
import fr.neatmonster.nocheatplus.checks.moving.MovingData;
import fr.neatmonster.nocheatplus.checks.moving.model.PlayerMoveData;
import fr.neatmonster.nocheatplus.checks.moving.model.PlayerMoveInfo;
import fr.neatmonster.nocheatplus.checks.moving.velocity.VelocityFlags;
import fr.neatmonster.nocheatplus.compat.AlmostBoolean;
import fr.neatmonster.nocheatplus.compat.Bridge1_13;
import fr.neatmonster.nocheatplus.compat.Bridge1_9;
import fr.neatmonster.nocheatplus.compat.BridgeMisc;
import fr.neatmonster.nocheatplus.compat.versions.ClientVersion;
import fr.neatmonster.nocheatplus.compat.versions.ServerVersion;
import fr.neatmonster.nocheatplus.components.NoCheatPlusAPI;
import fr.neatmonster.nocheatplus.components.data.ICheckData;
import fr.neatmonster.nocheatplus.components.data.IData;
import fr.neatmonster.nocheatplus.components.registry.factory.IFactoryOne;
import fr.neatmonster.nocheatplus.components.registry.feature.JoinLeaveListener;
import fr.neatmonster.nocheatplus.players.DataManager;
import fr.neatmonster.nocheatplus.players.IPlayerData;
import fr.neatmonster.nocheatplus.players.PlayerFactoryArgument;
import fr.neatmonster.nocheatplus.stats.Counters;
import fr.neatmonster.nocheatplus.utilities.TickTask;
import fr.neatmonster.nocheatplus.utilities.map.BlockProperties;
import fr.neatmonster.nocheatplus.utilities.moving.AuxMoving;
import fr.neatmonster.nocheatplus.utilities.moving.MovingUtil;
import fr.neatmonster.nocheatplus.worlds.WorldFactoryArgument;

/**
 * Class to combine some things, make available for other checks, or just because they don't fit into another section.<br>
 * This is registered before the FightListener.
 * Do note the registration order in fr.neatmonster.nocheatplus.NoCheatPlus.onEnable (within NCPPlugin).
 * 
 * @author asofold
 *
 */
@SuppressWarnings("UnstableApiUsage")
public class CombinedListener extends CheckListener implements JoinLeaveListener {

    protected final Improbable improbable = addCheck(new Improbable());
    
    private final Counters counters = NCPAPIProvider.getNoCheatPlusAPI().getGenericInstance(Counters.class);

    private final int idFakeInvulnerable = counters.registerKey("fakeinvulnerable");

    /** Location for temporary use with getLocation(useLoc). Always call setWorld(null) after use. Use LocUtil.clone before passing to other API. */
    final Location useLoc = new Location(null, 0, 0, 0); 

    /** Auxiliary functionality. */
    private final AuxMoving aux = NCPAPIProvider.getNoCheatPlusAPI().getGenericInstance(AuxMoving.class);

    @SuppressWarnings("unchecked")
    public CombinedListener() {
        super(CheckType.COMBINED);

        final NoCheatPlusAPI api = NCPAPIProvider.getNoCheatPlusAPI();
        // Register version/context-specific events.
        if (Bridge1_9.hasEntityToggleGlideEvent()) {
            queuedComponents.add(new Listener() {
                // Don't ignore cancelled events here (gliding is client-sided, correct me if I'm wrong).
                @EventHandler(priority = EventPriority.LOWEST)
                public void onToggleGlide(final EntityToggleGlideEvent event) {
                    final IPlayerData pData = DataManager.getPlayerData((Player)event.getEntity());
                    final MovingData data = pData.getGenericInstance(MovingData.class);
                    final PlayerMoveData lastMove = data.playerMoves.getFirstPastMove();
                    if (shouldDenyGlidingStart((Player)event.getEntity(), event.isGliding(), true)) {
                        event.setCancelled(true);
                    }
                }

                @EventHandler(ignoreCancelled = true, priority = EventPriority.MONITOR)
                public void onGlideStop(final EntityToggleGlideEvent event) {
                    if (event.isGliding() || !(event.getEntity() instanceof Player) || !TransactionChannel.isHooked()) {
                        return;
                    }
                    final IPlayerData pData = DataManager.getPlayerData((Player) event.getEntity());
                    final TransactionChannel channel = pData.getGenericInstance(TransactionChannel.class);
                    final NetData netData = pData.getGenericInstance(NetData.class);
                    // The flag goes out with the tracker at the end of a server tick. A stop from packet
                    // handling is only sent at the end of the next tick, after the next ping, so wait for two.
                    final int confirm = channel.getLastSent() + 2;
                    netData.queueGlideStop(confirm);
                    channel.addTask(confirm, () -> netData.acknowledgeGlideStop(confirm));
                }
            });
        }
        else {
            // If -for whatever reason- the event is not available, handle toggle gliding with PMEs
            queuedComponents.add(new Listener() {
                // We can ignore the event here, if cancelled, since the player will not be able to move anyway
                @EventHandler(ignoreCancelled = true, priority = EventPriority.MONITOR)
                public void onEventlessToggleGlide(final PlayerMoveEvent event) {
                    final PlayerMoveData thisMove = DataManager.getPlayerData(event.getPlayer()).getGenericInstance(MovingData.class).playerMoves.getCurrentMove();
                    final CombinedData data = DataManager.getPlayerData(event.getPlayer()).getGenericInstance(CombinedData.class);
                    // Assumption: we consider players toggle gliding on if they were not gliding before, and they now are.
                    if (shouldDenyGlidingStart(event.getPlayer(), Bridge1_9.isGliding(event.getPlayer()) && !data.wasGliding, false)) {
                        // Force-stop. 
                        // IMPORTANT: DO NOT CANCEL THE EVENT HERE!
                        event.getPlayer().setGliding(false);
                    } 
                }
            });
        }
        if (BridgeMisc.hasEntityChangePoseEvent()) {
            queuedComponents.add(new Listener() {
                @EventHandler(priority = EventPriority.MONITOR)
                public void onChangingPose(final EntityPoseChangeEvent event) {
                    handlePoseChangeEvent(event.getEntity(), event.getPose());
                }
            });
        }
        if (Bridge1_13.hasPlayerRiptideEvent()) {
            queuedComponents.add(new Listener() {
                @EventHandler(priority = EventPriority.MONITOR)
                public void onTridentRelease(final PlayerRiptideEvent event) {
                    onReleasingTrident(event.getPlayer(), event.getVelocity().clone());
                }
           });
        }

        // Register Data, Listener and Config.
        api.register(api.newRegistrationContext()
                // CombinedConfig
                .registerConfigWorld(CombinedConfig.class)
                .factory(new IFactoryOne<WorldFactoryArgument, CombinedConfig>() {
                    @Override
                    public CombinedConfig getNewInstance(WorldFactoryArgument arg) {
                        return new CombinedConfig(arg.worldData);
                    }
                })
                .registerConfigTypesPlayer()
                .context() //
                // CombinedData
                .registerDataPlayer(CombinedData.class)
                .factory(new IFactoryOne<PlayerFactoryArgument, CombinedData>() {
                    @Override
                    public CombinedData getNewInstance(PlayerFactoryArgument arg) {
                        return new CombinedData();
                    }
                })
                .addToGroups(CheckType.MOVING, false, IData.class, ICheckData.class)
                .removeSubCheckData(CheckType.COMBINED, true)
                .context() //
                );
    }
    
    /**
     * Sets whether the player has released a trident with riptide on, which will propel the player in air or water.
     *
     * @param player 
     * @param vel Riptide velocity.
     */
    public void onReleasingTrident(Player player, Vector vel) {
        final IPlayerData pData = DataManager.getPlayerData(player);
        final MovingData data = pData.getGenericInstance(MovingData.class);
        data.setTridentReleaseEvent(AlmostBoolean.MAYBE);
    }

    /** 
     * Judge if the player can effectively start to glide.
     * 
     * @param player
     * @param toggledOn Based on an assumption, if the proper event isn't there.
     * @param isToggleGlideEvent Whether this method gets called from the actual ToggleGlideEvent or from a PlayerMoveEvent.
     * @return True, if the player cannot start glide.
     */
    private boolean shouldDenyGlidingStart(final Player player, boolean toggledOn, boolean isToggleGlideEvent) {
        if (toggledOn) {
            final PlayerMoveInfo info = aux.usePlayerMoveInfo();
            info.set(player, player.getLocation(info.useLoc), null, 0.0001); // Only restrict very near ground.
            final IPlayerData pData = DataManager.getPlayerData(player);
            final MovingData data = pData.getGenericInstance(MovingData.class);
            final boolean res = !MovingUtil.canLiftOffWithElytra(player, info.from, data);
            final PlayerMoveData lastMove = data.playerMoves.getFirstPastMove();
            info.cleanup();
            aux.returnPlayerMoveInfo(info);
            // Smoothen the transition by fake using velocity.
            if (!isToggleGlideEvent && res) {
                data.addVelocity(player, pData.getGenericInstance(MovingConfig.class), lastMove.xAllowedDistance, lastMove.yAllowedDistance, lastMove.zAllowedDistance, VelocityFlags.FAKED);
            }
            if (res && pData.isDebugActive(CheckType.MOVING)) {
                debug(player, "Prevent toggle glide on (cheat prevention, " + (isToggleGlideEvent ? "ToggleGlideEvent)" : "PlayerMoveEvent)"));
            }
            return res;
        }
        // Did not toggle on.
        return false;
    }
    
    /** 
     * Check if this gliding phase should be aborted (We validate both toggle glide and gliding). 
     */
    @EventHandler(ignoreCancelled = true, priority = EventPriority.LOWEST)
    public void onGlidingPhase(final PlayerMoveEvent event) {
        final IPlayerData pData = DataManager.getPlayerData(event.getPlayer());
        final MovingData data = pData.getGenericInstance(MovingData.class);
        if (!Bridge1_9.isGliding(event.getPlayer())) {
            // No gliding, no deal.
            return;
        }
        final PlayerMoveInfo info = aux.usePlayerMoveInfo();
        info.set(event.getPlayer(), event.getPlayer().getLocation(info.useLoc), null, 0.0001);
        if (MovingUtil.canStillGlide(event.getPlayer(), info.from, data)) {
            // Nothing to do.
            info.cleanup();
            aux.returnPlayerMoveInfo(info);
            return;
        }
        // Abort this gliding phase (i.e.: the player collided with water, elytra broke mid-flight etc...).
        event.getPlayer().setGliding(false);
        info.cleanup();
        aux.returnPlayerMoveInfo(info);
        final PlayerMoveData lastMove = data.playerMoves.getFirstPastMove();
        // Smoothen the transition by fake using velocity.
        if (!Bridge1_9.hasEntityToggleGlideEvent()) {
            data.addVelocity(event.getPlayer(), pData.getGenericInstance(MovingConfig.class), lastMove.xAllowedDistance, lastMove.yAllowedDistance, lastMove.zAllowedDistance, VelocityFlags.FAKED);
        }
        if (pData.isDebugActive(CheckType.MOVING)) {
            debug(event.getPlayer(), "Abort gliding phase.");
        }
    }
    
    /**
     * Handles the discrepancy between the definitions of "sneaking" in Bukkit and Minecraft.
     * 
     * <p>
     * In Bukkit, sneaking is defined as simply pressing the shift key. Both {@link Player#isSneaking()}
     * and {@link PlayerToggleSneakEvent} are triggered by action packets ({@code PRESS/RELEASE_SHIFT_KEY}). 
     * However, in Minecraft, sneaking refers to being in the crouch or crawl <b>pose</b> 
     * (the latter introduced in 1.14. Check {@code isMovingSlowly()} method in client code).
     * </p>
     * <p>
     * Historically (up to Minecraft 1.9), a player could enter the crouching pose 
     * only by pressing the shift key. Thus, Bukkit's assumption that 
     * <b>sneaking</b> equals <b>shifting</b> was acceptable. However, this equivalence is no longer true 
     * due to Mojang's introduction of additional player actions that can alter poses:
     * </p>
     * <ul>
     *   <li><b>Elytra gliding (1.9+):</b> changes the player's pose to gliding.</li>
     *   <li><b>Same goes for swimming and riptiding (1.13+).</li>
     *   <li><b>On 1.14+, the player's bounding box is contracted when sneaking</b>, 
     *       allowing to enter into 1.5-block-high spaces and stay in the crouching pose, regardless of key presses, until the player exits such an area. 
     *       This means, a player can spam the shift key without ever leaving the pose in these areas.</li>
     *   <li><b>Crawl mode (1.14+):</b> automatically activates if the player is constricted in 
     *       areas with a ceiling lower than 1.5 blocks (e.g., under trapdoors). 
     *       When crawling, movement is always slowed down regardless of shift key presses. 
     *       Moreover, crawling shares the same pose as swimming, and Minecraft determines 
     *       crawling status by checking if the player is in the swimming pose and not in water 
     *       (see: {@code LocalPlayer.java -> aiStep() -> isMovingSlowly() -> isVisuallyCrawling()}).</li>
     * </ul>
     * <p>
     * Therefore, Bukkit's methods/event can no longer be relied upon to determine if a player should move slower, as 
     * they are associated with shift key presses and not player poses; and we need to know this for the horizontal speed prediction
     * </p>
     * <p>
     * On Minecraft 1.14 and higher, sneaking status should be set using 
     * {@code EntityPoseChangeEvent} instead of {@code PlayerToggleSneakEvent}. 
     * For legacy clients, poses like crawling do not exist, so sneaking can be determined 
     * solely by checking for shift key presses.
     * </p>
     * <hr><br>NOTE: the pose is updated at the end of the tick</hr>
     */
    private void handlePoseChangeEvent(final Entity entity, final Pose newPose) {
        if (!(entity instanceof Player)) {
            return;
        }
        final Player player = (Player) entity;
        final IPlayerData pData = DataManager.getPlayerData(player);
        if (pData.getClientVersion().isLowerThan(ClientVersion.V_1_14)) {
            // Sneaking status is set on PlayerToggleSneakEvents.
            return;
        }
        final MovingConfig cc = pData.getGenericInstance(MovingConfig.class);
        if (newPose.equals(Pose.SWIMMING) && !BlockProperties.isInWater(player, player.getLocation(), cc.yOnGround)) {
            // isVisuallyCrawling()...
            pData.setCrouching(true);
            return;
        }
        if (newPose.equals(Pose.SNEAKING)) {
            // Sneaking...
            pData.setCrouching(true);
            return;
        }
        // Entered another pose...
        pData.setCrouching(false);
    }
    
    private final boolean isLowerthan1_7 = ServerVersion.isLowerThan("1.7");
    private final boolean isLowerthan1_8 = ServerVersion.isLowerThan("1.8");
    private final boolean isLowerthan1_9 = ServerVersion.isLowerThan("1.9");
    private final boolean isLowerthan1_10 = ServerVersion.isLowerThan("1.10");
    private final boolean isLowerthan1_11_1 = ServerVersion.isLowerThan("1.11.1");
    private final boolean isB1_11_2_1_12_1 = ServerVersion.isMinecraftVersionBetween("1.11.1", true, "1.12.2", false);
    private final boolean isLowerthan1_13 = ServerVersion.isLowerThan("1.13");
    private final boolean isLowerthan1_14 = ServerVersion.isLowerThan("1.14");
    private final boolean isLowerthan1_15 = ServerVersion.isLowerThan("1.15");
    private final boolean isLowerthan1_18 = ServerVersion.isLowerThan("1.18");
    private final boolean is1_18 = ServerVersion.isMinecraftVersionBetween("1.18", true, "1.18.2", false);
    private final boolean isLowerthan1_20 = ServerVersion.isLowerThan("1.20");
    private final boolean isB1_20_1_20_5 = ServerVersion.isMinecraftVersionBetween("1.20", true, "1.20.6", false);
    private final boolean isLowerthan1_21_2 = ServerVersion.isLowerThan("1.21.2");
    private final boolean is1_21_2_1_21_5 = ServerVersion.isMinecraftVersionBetween("1.21.2", true, "1.21.5", false);
    private final boolean is1_21_5_1_21_8 = ServerVersion.isMinecraftVersionBetween("1.21.5", true, "1.21.8", false);
    private final boolean isLowerthan1_26 = ServerVersion.isLowerThan("26.1");
    private final boolean is26 = ServerVersion.isLowerThan("26.3");
    private final boolean isLowerthan1_27 = ServerVersion.isLowerThan("27");
    
    private ClientVersion configurePlayerVersion(final IPlayerData pData, final boolean debug) {
        if (isLowerthan1_7) {
            return ClientVersion.LOWER_THAN_KNOWN_VERSIONS;
        }
        if (isLowerthan1_8) {
            return ClientVersion.V_1_7_10;
        }
        if (isLowerthan1_9) {
            return ClientVersion.V_1_8;
        }
        if (isLowerthan1_10) {
            return ClientVersion.V_1_9;
        }
        if (isLowerthan1_11_1) {
            return ClientVersion.V_1_10;
        }
        if (isB1_11_2_1_12_1) {
            return ClientVersion.V_1_11_1;
        }
        if (isLowerthan1_13) {
            return ClientVersion.V_1_12_2;
        }
        if (isLowerthan1_14) {
            return ClientVersion.V_1_13;
        }
        if (isLowerthan1_15) {
            return ClientVersion.V_1_14;
        }
        if (isLowerthan1_18) {
            return ClientVersion.V_1_17;
        }
        if (is1_18) {
            return ClientVersion.V_1_18;
        }
        if (isLowerthan1_20) {
            return ClientVersion.V_1_18_2;
        }
        if (isB1_20_1_20_5) {
            return ClientVersion.V_1_20;
        }
        if (isLowerthan1_21_2) {
            return ClientVersion.V_1_20_6;
        }
        if (is1_21_2_1_21_5) {
            return ClientVersion.V_1_21_4;
        }
        if (is1_21_5_1_21_8) {
            return ClientVersion.V_1_21_7;
        }
        if (isLowerthan1_26) {
            return ClientVersion.V_1_21_11;
        }
        if (is26) {
            return ClientVersion.V_26_1;
        }
        if (isLowerthan1_27) {
            return ClientVersion.V_26_4;
        }
        return ClientVersion.HIGHER_THAN_KNOWN_VERSIONS;
    }
    
    @Override
    public void playerJoins(final Player player) {
        final IPlayerData pData = DataManager.getPlayerData(player);
        final CombinedData data = pData.getGenericInstance(CombinedData.class);
        final CombinedConfig cc = pData.getGenericInstance(CombinedConfig.class);
        final boolean debug = pData.isDebugActive(checkType);
        // NCP will first set the ID version. If: protocolsupport/viaversion, cncp are all present, then CNCP will override the version set by protocolsupport/viaversion.
        pData.setClientVersionID(configurePlayerVersion(pData, debug).getProtocolVersion());
        if (cc.invulnerableCheck 
            && (cc.invulnerableTriggerAlways || cc.invulnerableTriggerFallDistance && player.getFallDistance() > 0)) {
            final int invulnerableTicks = mcAccess.getHandle().getInvulnerableTicks(player);
            if (invulnerableTicks == Integer.MAX_VALUE) {
                if (debug) {
                    debug(player, "Invulnerable ticks could not be determined.");
                }
            } 
            else {
                final int ticks = cc.invulnerableInitialTicksJoin >= 0 ? cc.invulnerableInitialTicksJoin : invulnerableTicks;
                data.invulnerableTick = TickTask.getTick() + ticks;
                mcAccess.getHandle().setInvulnerableTicks(player, 0);
            }
        }
        // Needed because a player may log in and be already crouching or crawling due to accessibility features..
        final MovingConfig mCC = pData.getGenericInstance(MovingConfig.class);
        if (BridgeMisc.hasEntityChangePoseEvent()) {
            if (player.getPose().equals(Pose.SWIMMING) && !BlockProperties.isInWater(player, player.getLocation(), mCC.yOnGround)) {
                // isVisuallyCrawling()...
                pData.setCrouching(true);
            } 
            else if (player.getPose().equals(Pose.SNEAKING)) {
                // Sneaking...
                pData.setCrouching(true);
            }
        }
    }
    
    @EventHandler(priority = EventPriority.MONITOR)
    public void onLeftClickingBlocksOrAir(final PlayerInteractEvent event) {
        final Player player = event.getPlayer();
        if (event.getAction() != Action.LEFT_CLICK_AIR && event.getAction() != Action.LEFT_CLICK_BLOCK) {
            return;
        }
        if (BridgeMisc.mayLungeForward(player)) {
            final IPlayerData pData = DataManager.getPlayerData(player);
            final PlayerMoveData thisMove = pData.getGenericInstance(MovingData.class).playerMoves.getCurrentMove();
            thisMove.lungingForward = true;
            if (pData.isDebugActive(CheckType.MOVING)) {
                debug(player, "Set lunging forward flag in this move.");
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerRespawn(final PlayerRespawnEvent event) {
        final Player player = event.getPlayer();
        final IPlayerData pData = DataManager.getPlayerData(player);
        final CombinedData data = pData.getGenericInstance(CombinedData.class);
        data.resetImprobableData();
        pData.getGenericInstance(NetData.class).clearFlyingQueue();
        // (Let the player decide)
        // pData.setSprintingState(false);
        // pData.setCrouchingState(false);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerDeath(final PlayerDeathEvent event) {
        final Player player = event.getEntity();
        final IPlayerData pData = DataManager.getPlayerData(player);
        final CombinedData data = pData.getGenericInstance(CombinedData.class);
        data.resetImprobableData();
        pData.setSprintingState(false);
        pData.getGenericInstance(NetData.class).clearFlyingQueue();
        pData.setCrouching(false);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onGameModeChange(final PlayerGameModeChangeEvent event) {
        final Player player = event.getPlayer();
        final IPlayerData pData = DataManager.getPlayerData(player);
        final CombinedData data = pData.getGenericInstance(CombinedData.class);
        // If gamemode changes, then we can safely drop Improbable's data.
        data.resetImprobableData();
    }

    @Override
    public void playerLeaves(final Player player) {
        final IPlayerData pData = DataManager.getPlayerData(player);
        final CombinedData data = pData.getGenericInstance(CombinedData.class);
        data.resetImprobableData();
    }
    
    /** NOTE: Cancelling does nothing. It won't stop players from sneaking.*/
    @EventHandler(priority = EventPriority.MONITOR)
    public void onToggleShiftKey(final PlayerToggleSneakEvent event) {
        final IPlayerData pData = DataManager.getPlayerData(event.getPlayer());
        // Always set whenever the player presses the shift key.
        pData.setIsShiftKeyPressed(event.isSneaking());
        if (pData.getClientVersion().isAtLeast(ClientVersion.V_1_14) && BridgeMisc.hasEntityChangePoseEvent()) {
            // Handle via actual poses.
            return;
        }
        // Legacy client and/or server, poses are not available.
        // TODO: Actually, do legacy players (i.e.: 1.9 player) fire EntityPoseChangeEvent on newer servers?
        if (!event.isSneaking()) {
            // Player was sneaking and they now toggled it off.
            pData.setCrouching(false);
            return;
        }
        if (Bridge1_13.isSwimming(event.getPlayer()) || Bridge1_9.isGliding(event.getPlayer()) || Bridge1_13.isRiptiding(event.getPlayer())) {
            // Bukkit's ambiguous "isShift()" method would return true for all these cases, but like we've said above, sneaking is determined by player poses, not shift key presses. Just ignore.
            pData.setCrouching(false);
            return;
        }
        // Legacy clients can only enter the CROUCHING pose if they press the shift key, so in this case shifting does equal sneaking.
        pData.setCrouching(true);
    }

    /** NOTE: Cancelling does nothing. It won't stop players from sprinting. So, don't ignore cancelled events. */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onToggleSprint(final PlayerToggleSprintEvent event) {
        final IPlayerData pData = DataManager.getPlayerData(event.getPlayer());
        if (!event.isSprinting()) {
            // Player was sprinting and they now toggled it off.
            pData.setSprintingState(false);
            return;
        }
        final boolean allowed = canStartSprinting(event, pData);
        pData.setSprintingState(allowed);
        pData.getGenericInstance(NetData.class).confirmSprintStart(event.getPlayer().getLocation(), allowed && !event.isCancelled());
    }

    private boolean canStartSprinting(final PlayerToggleSprintEvent event, final IPlayerData pData) {
        ////////////////////////////////////////////////////////////////////////////////
        // Player toggled sprinting on: check if they can actually start to sprint... //
        ////////////////////////////////////////////////////////////////////////////////
        // TODO: This stuff might need to be latency compensated.
        // TODO: Wall collision
        // TODO: Attack slow-down
        if (pData.isInCrouchingPose() && !canStandAfterReleasingShift(event.getPlayer(), pData)) {
            // ...In 1.14 and lower, players cannot sprint and sneak at the same time.
            // On 1.14 and higher, players can sneak while sprinting if they were sprinting beforehand.
            // NOTE: THE BUG ABOVE WAS FIXED WITH THE "WINTER DROP" (around 1.21.3).
            // We do not check for this as it is not worth it at all. Latency and desyncing issues make it too hard handle.
            // NOTE2: Mojang reverted the bug fix above!!
            return false;
        }
        if (BridgeMisc.isUsingItem(event.getPlayer())) {
            // ...In 1.14 and lower, players cannot sprint and use an item at the same time.
            // On 1.14 and higher, players can use an item while sprinting if they were sprinting beforehand.
            // NOTE: THE BUG ABOVE WAS FIXED WITH THE "WINTER DROP" (around 1.21.3).
            // We do not check for this as it is not worth it at all. Latency and desyncing issues make it too hard handle.
            // NOTE2: Mojang reverted the bug fix above!!
            return false;
        }
        if (event.getPlayer().getFoodLevel() <= 5) {
            // ...Cannot toggle sprint with low hunger.
            return false;
        }
        if (event.getPlayer().hasPotionEffect(PotionEffectType.BLINDNESS)) {
            // ...Blindness does not break sprinting if the player receives it while already sprinting.
            // The next toggle sprint event however will set it to false.
            return false;
        }
        if (BridgeMisc.isVisuallyCrawling(event.getPlayer())) {
            // ...You cannot toggle sprint in a crawling area, unless you enter it while already sprinting.
            return false;
        }
        // Otherwise, legit.
        return true;
    }

    private boolean canStandAfterReleasingShift(final Player player, final IPlayerData pData) {
        if (pData.getClientVersion() != ClientVersion.V_26_4) {
            return false;
        }
        final PlayerMoveInfo info = aux.usePlayerMoveInfo();
        try {
            final Location location = player.getLocation(info.useLoc);
            if (!pData.getGenericInstance(NetData.class).hasSprintStartWithShiftReleased(location)) {
                return false;
            }
            info.set(player, location, null, 0.0001);
            // Bukkit can still expose the previous crouching pose when it handles START_SPRINTING.
            return !info.from.seekCollisionAbove(0.3, false);
        }
        finally {
            aux.returnPlayerMoveInfo(info);
        }
    }
    
    /** Cancelled events can still affect movement speed, since the mechanic we're checking is client-sided, so don't skip this listener */
    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true) 
    public void onAttackingEntities(final EntityDamageByEntityEvent event) {
        final Entity attacker = event.getDamager();
        final Entity damaged = event.getEntity();
        if (!(attacker instanceof Player)) {
            return;
        }
        if (!(damaged instanceof LivingEntity) || damaged.isDead() || !damaged.isValid()) {
            return;
        }
        // (uh... Maybe cut down boilerplate just a smidge...)
        final Player player = (Player) attacker;
        final IPlayerData pData = DataManager.getPlayerData(player);
        final MovingData data = pData.getGenericInstance(MovingData.class);
        final MovingConfig cc = pData.getGenericInstance(MovingConfig.class);
        final ItemStack stack = Bridge1_9.getItemInMainHand(player);
        final PlayerMoveInfo moveInfo = aux.usePlayerMoveInfo();
        final Location loc =  player.getLocation(useLoc);
        // This (odd) vanilla mechanic can be found in Player/EntityHuman.java.attack()
        // If the player is sprint-attacking or is attacking with a knockback-equipped weapon, speed is slowed down and the sprinting status will reset.
        moveInfo.set(player, loc, null, cc.yOnGround);
        if (!MovingUtil.shouldCheckSurvivalFly(player, moveInfo.from, null, data, cc, pData)) {
            // Clean-up
            useLoc.setWorld(null);
            aux.returnPlayerMoveInfo(moveInfo);
            return;
        }
        final PlayerMoveData thisMove = data.playerMoves.getCurrentMove();
        if (BridgeMisc.mayLungeForward(player)) {
            thisMove.lungingForward = true;
            if (pData.isDebugActive(CheckType.MOVING)) {
                debug(player, "Set lunging forward flag in this move.");
            }
        }
        if (pData.isSprinting() || !BlockProperties.isAir(stack) && stack.getEnchantmentLevel(Enchantment.KNOCKBACK) > 0) {
            thisMove.hasAttackSlowDown = true;
            if (pData.isDebugActive(CheckType.MOVING)) {
                debug(player, "Set attack slow down flag in this move.");
            }
        }
        // Clean-up
        useLoc.setWorld(null);
        aux.returnPlayerMoveInfo(moveInfo);
    }
    
    /** We listen to entity damage events for the Invulnerable feature.*/
    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onEntityDamage(final EntityDamageEvent event) {
        final Entity entity = event.getEntity();
        if (!(entity instanceof Player)) {
            return;
        }
        final Player  player = (Player) entity;
        final IPlayerData pData = DataManager.getPlayerData(player);
        final CombinedConfig cc = pData.getGenericInstance(CombinedConfig.class);
        if (!cc.invulnerableCheck) {
            return;
        }
        final DamageCause cause = event.getCause();
        // Ignored causes.
        if (cc.invulnerableIgnore.contains(cause)) {
            return;
        }
        // Modified invulnerable ticks.
        Integer modifier = cc.invulnerableModifiers.get(cause);
        if (modifier == null) modifier = cc.invulnerableModifierDefault;
        final CombinedData data = pData.getGenericInstance(CombinedData.class);
        // TODO: account for tick task reset ? [it should not though, due to data resetting too, but API would allow it]
        if (TickTask.getTick() >= data.invulnerableTick + modifier) {
            return;
        }
        // Still invulnerable.
        event.setCancelled(true);
        counters.addPrimaryThread(idFakeInvulnerable, 1);
    }
}
