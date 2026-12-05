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
package fr.neatmonster.nocheatplus.compat.cbreflect.reflect;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

import fr.neatmonster.nocheatplus.compat.versions.ServerVersion;
import fr.neatmonster.nocheatplus.utilities.ReflectionUtil;

public class ReflectLivingEntity extends ReflectEntity {

    public final Method nmsGetHealth;
    public final Field nmsDeathTicks;
    @MostlyHarmless()
    public final Method nmsclearActiveItem;

    public ReflectLivingEntity(ReflectBase base, ReflectAxisAlignedBB reflectAxisAlignedBB, ReflectDamageSource damageSource, boolean is26) throws ClassNotFoundException {
        this(base, reflectAxisAlignedBB, damageSource, Class.forName(base.obcPackageName + ".entity.CraftLivingEntity"), Class.forName(base.nmsPackageName + (is26 ? ".LivingEntity" : ".EntityLiving")));
    }

    public ReflectLivingEntity(ReflectBase base, ReflectAxisAlignedBB reflectAxisAlignedBB, ReflectDamageSource damageSource, Class<?> obcClass, Class<?> nmsClass) throws ClassNotFoundException {
        super(base, reflectAxisAlignedBB, damageSource, obcClass, nmsClass);
        this.nmsGetHealth = ReflectionUtil.getMethodNoArgs(nmsClass, "getHealth"); 
        this.nmsDeathTicks = seekdeathTimeField(nmsClass, int.class);
        this.nmsclearActiveItem = seekClearActiveItemMethod(nmsClass);
    }

    private Field seekdeathTimeField(Class<?> nmsClass, Class<?> type) {
        // Data: 
        // {legacy=deathTicks, 
        // 26=deathTime, 
        // 1.15=ay, 
        // 1.16=ax, 
        // 1.16.2=aq, 
        // 1.17=aN, 
        // 1.18=aO, 
        // 1.18.2=aN, 
        // 1.19.4=aL, 
        // 1.20.2=aM, 
        // 1.20.5=aQ, 
        // 1.21.2=aP, 
        // 1.21.6=bl, 
        // 1.21.9=bv, 
        // 1.21.11=bw}
        if (ServerVersion.isMinecraftVersionUnknown()) {
            // Safeguard
            // TODO: Assume legacy perhaps?
            return null;
        }
        if (ServerVersion.isLowerThan("1.15")) {
            // 1.6 (?) to 1.14.4
            return ReflectionUtil.getField(nmsClass, "deathTicks", type);
        }
        if (ServerVersion.isAtLeast("1.15") && ServerVersion.isLowerThan("1.16")) {
            // 1.15 to 1.15.2
            return ReflectionUtil.getField(nmsClass, "ay", type);
        }
        if (ServerVersion.isAtLeast("1.16") && ServerVersion.isLowerThan("1.16.2")) {
            // 1.16 to 1.16.1
            return ReflectionUtil.getField(nmsClass, "ax", type);
        }
        if (ServerVersion.isAtLeast("1.16.2") && ServerVersion.isLowerThan("1.17")) {
            // 1.16.2 to 1.16.5
            return ReflectionUtil.getField(nmsClass, "aq", type);
        }
        if (ServerVersion.isAtLeast("1.17") && ServerVersion.isLowerThan("1.18")) {
            // 1.17 to 1.17.1
            return ReflectionUtil.getField(nmsClass, "aN", type);
        }
        if (ServerVersion.isAtLeast("1.18") && ServerVersion.isLowerThan("1.18.2")) {
            // 1.18 to 1.18.1
            return ReflectionUtil.getField(nmsClass, "aO", type);
        }
        if (ServerVersion.isAtLeast("1.18.2") && ServerVersion.isLowerThan("1.19.4")) {
            // 1.18.2 to 1.19.3
            return ReflectionUtil.getField(nmsClass, "aN", type);
        }
        if (ServerVersion.isAtLeast("1.19.4") && ServerVersion.isLowerThan("1.20.2")) {
            // 1.19.4 to 1.20.1
            return ReflectionUtil.getField(nmsClass, "aL", type);
        }
        if (ServerVersion.isAtLeast("1.20.2") && ServerVersion.isLowerThan("1.20.5")) {
            // 1.20.2 to 1.20.4
            return ReflectionUtil.getField(nmsClass, "aM", type);
        }
        if (ServerVersion.isAtLeast("1.20.5") && ServerVersion.isLowerThan("1.21.2")) {
            // 1.20.5 to 1.21.1
            return ReflectionUtil.getField(nmsClass, "aQ", type);
        }
        if (ServerVersion.isAtLeast("1.21.2") && ServerVersion.isLowerThan("1.21.6")) {
            // 1.21.2 to 1.21.5
            return ReflectionUtil.getField(nmsClass, "aP", type);
        }
        if (ServerVersion.isAtLeast("1.21.6") && ServerVersion.isLowerThan("1.21.9")) {
            // 1.21.6 to 1.21.8
            return ReflectionUtil.getField(nmsClass, "bl", type);
        }
        if (ServerVersion.isAtLeast("1.21.9") && ServerVersion.isLowerThan("1.21.11")) {
            // 1.21.9 to 1.21.10
            return ReflectionUtil.getField(nmsClass, "bv", type);
        }
        if (ServerVersion.isAtLeast("1.21.11") && ServerVersion.isLowerThan("26.0")) {
            // 1.21.11 to 1.21.12
            return ReflectionUtil.getField(nmsClass, "bw", type);
        }
        if (ServerVersion.isAtLeast("26.0")) {
            // 26.0 and above
            return ReflectionUtil.getField(nmsClass, "deathTime", type);
        }
        return null;
    }
    
    private Method seekClearActiveItemMethod(Class<?> nmsClass) {
        // void releaseUsingItem() -> ge (1.21.11)
        //                            fT (1.21.9-1.21.10)
        //                            fL (1.21.8 and possibly down to .6)
        //                            fE(1.21.2-1.21.5)
        //                            fw(1.21-1.21.1)
        //                            fA(1.20.5-1.20.6)
        //                            fs(1.20.4)
        //                            fr(1.20.2)
        //                            fn(1.20)
        //                            fj(1.19-19.4)
        //                            eR(1.18.2)
        //                            eQ(1.18)
        //                            eK(1.17.1)
        //                            eJ(1.17)
        //                            eb(1.16.4)
        //                            ea(1.16.3)
        //                            dG(1.15)
        //                            clearActiveItem(1.13-???)
        String[] methodname = {"ge", "fT", "fL", "fE", "fw", "fA", "fs", "fr", "fn", "fj", "eR", "eQ", "eK", "eJ", "eb", "ea", "dG", "clearActiveItem", "releaseUsingItem"};
        for (String name : methodname) {
            Method method = ReflectionUtil.getMethodNoArgs(nmsClass, name);
            if (method != null) return method;
        }
        return null;
    }
}
