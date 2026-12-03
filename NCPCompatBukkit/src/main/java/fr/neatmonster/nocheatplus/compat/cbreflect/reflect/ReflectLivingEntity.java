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

import fr.neatmonster.nocheatplus.utilities.ReflectionUtil;

public class ReflectLivingEntity extends ReflectEntity {

    public final Method nmsGetHealth;
    public final Field nmsDeathTicks;
    @MostlyHarmless()
    public final Method nmsclearActiveItem;

    public ReflectLivingEntity(ReflectBase base, ReflectAxisAlignedBB reflectAxisAlignedBB, ReflectDamageSource damageSource) throws ClassNotFoundException {
        this(base, reflectAxisAlignedBB, damageSource, Class.forName(base.obcPackageName + ".entity.CraftLivingEntity"), Class.forName(base.nmsPackageName + ".EntityLiving"));
    }

    public ReflectLivingEntity(ReflectBase base, ReflectAxisAlignedBB reflectAxisAlignedBB, ReflectDamageSource damageSource, Class<?> obcClass, Class<?> nmsClass) throws ClassNotFoundException {
        super(base, reflectAxisAlignedBB, damageSource, obcClass, nmsClass);
        this.nmsGetHealth = ReflectionUtil.getMethodNoArgs(nmsClass, "getHealth"); 
        this.nmsDeathTicks = null;//seekdeathTimeField(nmsClass, int.class);
        this.nmsclearActiveItem = seekClearActiveItemMethod(nmsClass);
    }

    private Field seekdeathTimeField(Class<?> nmsClass, Class<?> type) {
        // Data: {legacy, 26, 1.15, 1.16, 1.16.2, 1.17, 1.18, 1.18.2, 1.19.4, 1.20.2, 1.20.5, 1.21.2, 1.21.6, 1.21.9, 1.21.11}
        final String[] deathTime = {"deathTicks", "deathTime", "ay", "ax", "aq", "aN", "aO", "aN", "aL", "aM", "aQ", "aP", "bl", "bv", "bw"};
        for (String name : deathTime) {
            Field deathTimeF = ReflectionUtil.getField(nmsClass, name, type);
            if (deathTimeF != null) return deathTimeF;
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
