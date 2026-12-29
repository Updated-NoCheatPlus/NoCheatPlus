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
package fr.neatmonster.nocheatplus.checks.moving.envelope.workaround;

import org.bukkit.entity.Player;

import fr.neatmonster.nocheatplus.checks.combined.CombinedData;
import fr.neatmonster.nocheatplus.checks.net.entity.ClientEntityTracker;
import fr.neatmonster.nocheatplus.checks.moving.MovingConfig;
import fr.neatmonster.nocheatplus.checks.moving.MovingData;
import fr.neatmonster.nocheatplus.checks.moving.envelope.PhysicsEnvelope;
import fr.neatmonster.nocheatplus.checks.moving.model.PlayerMoveData;
import fr.neatmonster.nocheatplus.checks.workaround.WRPT;
import fr.neatmonster.nocheatplus.compat.Bridge1_9;
import fr.neatmonster.nocheatplus.compat.BridgeMisc;
import fr.neatmonster.nocheatplus.compat.versions.ClientVersion;
import fr.neatmonster.nocheatplus.compat.versions.ServerVersion;
import fr.neatmonster.nocheatplus.players.DataManager;
import fr.neatmonster.nocheatplus.players.IPlayerData;
import fr.neatmonster.nocheatplus.utilities.location.PlayerLocation;
import fr.neatmonster.nocheatplus.utilities.math.MathUtil;
import fr.neatmonster.nocheatplus.utilities.moving.Magic;


/**
 * Aim of this class is to provide a quick'n'dirty way of handling movements that cannot be predicted through ordinary means (not necessarily elegance), thus resorting to hard-coded magic.<br>
 * A few things to keep in mind:
 * <li> Before adding a workaround, you should attempt to handle the movement as intended by the client (or at as closely as NCP's infrastructure will allow): falling back to a workaround should be the last resort.</li>
 * <li> Each workaround must have proper documentation. Emphasis on "why" the workaround is needed in the first place.</li>
 * <li> Our aim is to nerf / limit what cheaters can do, not catching every single kind of cheat implementation. </li>
 * With this premise in mind then, a workaround should have limited room for exploitation: we prefer players not having to deal with false positives than catching low-level cheats in this instance.
 *    (If possible, do give an example on what kind of exploits might be enabled by the workaround)</li>
 * <li> Avoid adding too many [and nested, more than 2] conditions (like it was prior to the vDistRel rework). </li>
 * <li> To keep a better track / overview of workarounds, do make use of the workaround registry (append the "use" after all conditions. See the doc for it) </li>
 */ 
public class MagicWorkarounds {

    /**
     * Several non-predictable moves.
     * Some workarounds in here may be more 'structural' (read as: not intended to be a temporary solution, but rather a definitive "fix") than others.
     * 
     * @param data
     * @param fromOnGround
     * @param toOnGround
     * @param from
     * @param to
     * @param predictedDistance Will be overridden if this method returns true.
     * @return True, if a non-predictable case applies.
     */
    public static boolean checkPostPredictWorkaround(final MovingData data, final boolean fromOnGround, final boolean toOnGround, final PlayerLocation from, 
                                                     final PlayerLocation to, final double predictedDistance, final Player player, boolean isNormalOrPacketSplitMove) {
    	final PlayerMoveData lastMove = data.playerMoves.getFirstPastMove();
        final PlayerMoveData thisMove = data.playerMoves.getCurrentMove();
        final PlayerMoveData secondLastMove = data.playerMoves.getSecondPastMove();
        final IPlayerData pData = DataManager.getPlayerData(player);
        final MovingConfig cc = pData.getGenericInstance(MovingConfig.class);
        if (from.isInLiquid()) {
            return false;
        }
        
        return
              
               /*
                * 0: Allow moves with extremely little air times [for NCP].
                * Player leaves the ground for such a short period of time that the game never enforces gravity.
                * Happens when sprinting over small, 1-block wide gaps (the game does allow players to do so)
                * See: https://gyazo.com/c772058239ab28a8d976fe5a31959a82
                * // TODO: Check if this can be removed with the cient-on-ground envelope check.
                */
                !fromOnGround && toOnGround && lastMove.from.onGround && !lastMove.to.onGround && data.sfJumpPhase <= 1
                && lastMove.toIsValid && thisMove.hDistance > 0.18 && lastMove.yDistance == 0.0 && thisMove.yDistance == 0.0
                && data.ws.use(WRPT.W_M_SF_NO_GRAVITY_GAP)
                /*
                 * 0: Very specific case appeared on 1.20 and above: on stepping down a bed, the first friction move has speed of -0.047607
                 * instead of the regular (and predicted) gravity slope of -0.0784.
                 * (Unknown reason, as of now)
                 * // TODO: Actually, this has probably to do with the micro-bounce effect interacting weirdly with the collide() function when stepping down
                 */
                || pData.getClientVersion().isAtLeast(ClientVersion.V_1_20)
                && lastMove.from.onBouncyBlock && !lastMove.from.onSlimeBlock && !fromOnGround && !toOnGround && thisMove.yDistance < 0.0
                && lastMove.yDistance == 0.0 && MathUtil.inRange(-Magic.GRAVITY_ODD, thisMove.yDistance, -Magic.GRAVITY_VACC) && thisMove.hDistance > 0.1
                && data.ws.use(WRPT.W_M_SF_BED_STEP_DOWN)
               /*
                * 0: Allow the subsequent move of the one above as well, as it will still yield a false positive.
                * TODO: This can be fixed by reset ydist to 0 instead copy last(resetcond/flip toIsValid?). Still not sure how to do without uglier the code. Will be removed.
                * TODO: In or touched?
                */
                || thisMove.to.touchedPowderSnow && !secondLastMove.from.touchedPowderSnow && thisMove.yDistance < 0.0 && lastMove.yDistance < 0.0
                && data.ws.use(WRPT.W_M_SF_LANDING_ON_PWDSNW_FALLDIST_25)
                /*
                 * 0: With players breaking blocks beneath them.
                 * When a player breaks a block below them, several 0-yDistance moves will be sent to the server, while being off the ground (seemingly hovering above the just broken block) 
                 * After these moves, the player speeds down to the ground, landing on it.
                 * The client actually sent movement data to the server, but no PlayerMoveEvent is triggered due to the usual thresholds, causing the movements to stack until the next event.
                 * With sfHoverTicks and multiMoveCount accounted for, this should be exploit-free: the player remains near the ground and all movements stay within Bukkit’s minimum movement threshold.
                 */
                || thisMove.yDistance == 0.0 && data.sfHoverTicks <= 1
                && thisMove.multiMoveCount > 0 && thisMove.multiMoveCount <= 17 && PhysicsEnvelope.inAir(thisMove)
                && data.ws.use(WRPT.W_M_SF_DIGGING_DOWN)
                /*
                 * 0: Same case as above, but with a small y-distance (due to gravity).
                 */
                || lastMove.yDistance < 0.0 && data.sfHoverTicks <= cc.sfHoverTicks
                && thisMove.multiMoveCount > 0 && thisMove.multiMoveCount <= 2 && PhysicsEnvelope.inAir(thisMove)
                && data.ws.use(WRPT.W_M_SF_DIGGING_DOWN_2)
                /*
                * 0: Sbyte overflow. Still not fixed by Mojang (!!)
                * Levitation level over 127 = fall down at a fast or slow rate, depending on the value.
                * Nothing much to add here, this will effectively let players move freely. 
                */
                || Bridge1_9.getLevitationAmplifier(player) >= 127 && !Double.isInfinite(Bridge1_9.getLevitationAmplifier(player)) // Must check that the potion is still active here.
                && data.ws.use(WRPT.W_M_SF_SBYTE_OVERFLOW)
                ;
    }
}