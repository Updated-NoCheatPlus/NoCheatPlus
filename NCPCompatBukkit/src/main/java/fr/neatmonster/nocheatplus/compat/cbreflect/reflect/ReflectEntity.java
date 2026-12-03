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

import org.bukkit.entity.Entity;

import fr.neatmonster.nocheatplus.utilities.ReflectionUtil;

/**
 * Reflection for entity.
 * @author asofold
 *
 */
public class ReflectEntity extends ReflectGetHandleBase<Entity> {

    public final Field nmsWidth;
    public final Field nmsLength; // Something like height.
    @MostlyHarmless()
    public final Field nmsHeight; // Not anymore in 1.11.

    // TODO: Pre 1.7.10 would be a field: nmsBoundingBox
    public final Method nmsGetBoundingBox;

    public final Field nmsDead;

    public final Method nmsDamageEntity;

    private final Method nmsDamageEntityNew;

    public final boolean nmsDamageEntityInt;
    
    public final Field nmsInvulnerableTicks;

    public ReflectEntity(ReflectBase base, ReflectAxisAlignedBB reflectAxisAlignedBB, ReflectDamageSource damageSource) throws ClassNotFoundException {
        this(base, reflectAxisAlignedBB, damageSource, Class.forName(base.obcPackageName + ".entity.CraftEntity"), Class.forName(base.nmsPackageName + ".Entity"));
    }

    public ReflectEntity(ReflectBase base, ReflectAxisAlignedBB reflectAxisAlignedBB, ReflectDamageSource damageSource, Class<?> obcClass, Class<?> nmsClass) throws ClassNotFoundException {
        // base
        super(base, obcClass, nmsClass);

        // width, length (height)
        nmsWidth = ReflectionUtil.getField(nmsClass, "width", float.class);
        nmsLength = ReflectionUtil.getField(nmsClass, "length", float.class);
        nmsHeight = ReflectionUtil.getField(nmsClass, "height", float.class); // Rather old CB around 1.6.

        // dead
        nmsDead = ReflectionUtil.getField(nmsClass, "dead", boolean.class);
        nmsInvulnerableTicks = null;//seekinvulnerableTimeField(nmsClass, int.class);
        // damageEntity(...)
        // boolean hurt(net.minecraft.world.damagesource.DamageSource,float) -> a
        nmsDamageEntityNew = seekHurtMethod(nmsClass, new Class<?>[]{damageSource.nmsClass, float.class});
        nmsDamageEntity = nmsDamageEntityNew != null ? nmsDamageEntityNew : 
                          ReflectionUtil.getMethod(nmsClass, "damageEntity", 
                          new Class<?>[]{damageSource.nmsClass, float.class}, new Class<?>[]{damageSource.nmsClass, int.class});
        if (nmsDamageEntity != null) {
            nmsDamageEntityInt = nmsDamageEntity.getParameterTypes()[1] == int.class;
        } else {
            nmsDamageEntityInt = true; // Uncertain.
        }

        // getBoundingBox
        if (reflectAxisAlignedBB == null) {
            this.nmsGetBoundingBox = null;
        }
        else {
            this.nmsGetBoundingBox = ReflectionUtil.getMethodNoArgs(nmsClass, "getBoundingBox", reflectAxisAlignedBB.nmsClass);
        }
    }

    private Field seekinvulnerableTimeField(Class<?> nmsClass, Class<?> type) {
        // Data: {legacy, 26, 1.15, 1.16.2, 1.17, 1.18, 1.18.2, 1.19.4, 1.20.2, 1.20.5, 1.21.2, 1.21.6, 1.21.9}
        final String[] invulnerableTime = {"invulnerableTicks", "invulnerableTime", "Q", "P", "W", "X", "W", "ak", "al", "am", "aj", "aw", "ax"};
        for (String name : invulnerableTime) {
            Field invulnerableF = ReflectionUtil.getField(nmsClass, name, type);
            if (invulnerableF != null) return invulnerableF;
        }
        return null;
    }
    
    private Method seekHurtMethod(Class<?> clazz, Class<?>... arguments) {
        final String[] methodName = {"a", "hurt"};
        for (String name : methodName) {
            Method meth = ReflectionUtil.getMethod(clazz, name, arguments);
            if (meth != null) return meth;
        }
        return null;
    }

    @Override
    protected void fail() {
        // Unused.
    }

}
