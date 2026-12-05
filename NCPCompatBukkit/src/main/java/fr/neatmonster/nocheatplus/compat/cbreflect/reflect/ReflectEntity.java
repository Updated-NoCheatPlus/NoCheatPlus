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

import fr.neatmonster.nocheatplus.compat.versions.ServerVersion;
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
        nmsInvulnerableTicks = seekinvulnerableTimeField(nmsClass, int.class);
        // damageEntity(...)
        // boolean hurt(net.minecraft.world.damagesource.DamageSource,float) -> a
        nmsDamageEntityNew = seekHurtMethod(nmsClass, new Class<?>[]{damageSource.nmsClass, float.class});
        nmsDamageEntity = nmsDamageEntityNew != null ? nmsDamageEntityNew : 
                                                       ReflectionUtil.getMethod(nmsClass, "damageEntity", new Class<?>[]{damageSource.nmsClass, float.class}, new Class<?>[]{damageSource.nmsClass, int.class});
        nmsDamageEntityInt = nmsDamageEntity == null || nmsDamageEntity.getParameterTypes()[1] == int.class; // Uncertain.
        this.nmsGetBoundingBox = reflectAxisAlignedBB == null ? null : ReflectionUtil.getMethodNoArgs(nmsClass, "getBoundingBox", reflectAxisAlignedBB.nmsClass);
        
    }

    private Field seekinvulnerableTimeField(Class<?> nmsClass, Class<?> type) {
        /* Data: {
        legacy=invulnerableTicks, 
        26=invulnerableTime, 
        1.15=Q, 
        1.16.2=P, 
        1.17=W, 
        1.18=X, 
        1.18.2=W, 
        1.19.4=ak, 
        1.20.2=al, 
        1.20.5=am, 
        1.21.2=aj, 
        1.21.6=aw, 
        1.21.9=ax} */
        if (ServerVersion.isMinecraftVersionUnknown()) {
            // Safeguard.
            // TODO: Assume legacy perhaps?
            return null;
        }
        if (ReflectionUtil.getField(nmsClass, "invulnerableDuration", type) != null) {
            // Odd one out: in the official 1.21.11 mapping it's actually invulnerableTime, but somehow the field dump we got from the server is invulnerableDuration.
            return ReflectionUtil.getField(nmsClass, "invulnerableDuration", type);
        }
        if (ServerVersion.isLowerThan("1.15")) {
            // Legacy (but starting from when? from 1.6 till 1.15?)
            return ReflectionUtil.getField(nmsClass, "invulnerableTicks", type);
        }
        if (ServerVersion.isAtLeast("1.15") && ServerVersion.isLowerThan("1.16.2")) {
            // 1.15.x up to 1.16.1
            return ReflectionUtil.getField(nmsClass, "Q", type);
        }
        if (ServerVersion.isAtLeast("1.16.2") && ServerVersion.isLowerThan("1.17")) {
            // 1.16.2 up to 1.16.5
            return ReflectionUtil.getField(nmsClass, "P", type);
        }
        if (ServerVersion.isAtLeast("1.17") && ServerVersion.isLowerThan("1.18")) {
            // 1.17 up to 1.17.1
            return ReflectionUtil.getField(nmsClass, "W", type);
        }
        if (ServerVersion.isAtLeast("1.18") && ServerVersion.isLowerThan("1.18.2")) {
            // 1.18 up to 1.18.1
            return ReflectionUtil.getField(nmsClass, "X", type);
        }
        if (ServerVersion.isAtLeast("1.18.2") && ServerVersion.isLowerThan("1.19.4")) {
            // 1.18.2 up to 1.19.3
            return ReflectionUtil.getField(nmsClass, "W", type);
        }
        if (ServerVersion.isAtLeast("1.19.4") && ServerVersion.isLowerThan("1.20.2")) {
            // 1.19.4 up to 1.20.1
            return ReflectionUtil.getField(nmsClass, "ak", type);
        }
        if (ServerVersion.isAtLeast("1.20.2") && ServerVersion.isLowerThan("1.20.5")) {
            // 1.20.2 up to 1.20.4
            return ReflectionUtil.getField(nmsClass, "al", type);
        }
        if (ServerVersion.isAtLeast("1.20.5") && ServerVersion.isLowerThan("1.21.2")) {
            // 1.20.5 up to 1.21.1
            return ReflectionUtil.getField(nmsClass, "am", type);
        }
        if (ServerVersion.isAtLeast("1.21.2") && ServerVersion.isLowerThan("1.21.6")) {
            // 1.21.2 up to 1.21.5
            return ReflectionUtil.getField(nmsClass, "aj", type);
        }
        if (ServerVersion.isAtLeast("1.21.6") && ServerVersion.isLowerThan("1.21.9")) {
            // 1.21.6 up to 1.21.8
            return ReflectionUtil.getField(nmsClass, "aw", type);
        }
        if (ServerVersion.isAtLeast("1.21.9") && ServerVersion.isLowerThan("26.0")) {
            // 1.21.9 up to 1.21.11
            return ReflectionUtil.getField(nmsClass, "ax", type);
        }
        if (ServerVersion.isAtLeast("26.0")) {
            // Modern - no obfuscation.
            return ReflectionUtil.getField(nmsClass, "invulnerableTime", type);
        }
        // No match
        return null;
    }
    
    private Method seekHurtMethod(Class<?> clazz, Class<?>... arguments) {
        final String[] methodName = {"a", "hurt"};
        for (String name : methodName) {
            Method method = ReflectionUtil.getMethod(clazz, name, arguments);
            if (method != null) return method;
        }
        return null;
    }

    @Override
    protected void fail() {
        // Unused.
    }

}
