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

import java.lang.reflect.Method;

import fr.neatmonster.nocheatplus.utilities.ReflectionUtil;
/**
 * Normally correct call would be hurt(p_367431_, Entity.damageSources().fall(), 1.0);
 */
public class ReflectDamageSources {
    
    public Class<?> nmsClass;

    public Method nmsDamageSources;
    public Method nmsfall;

    public ReflectDamageSources(ReflectBase base, ReflectDamageSource reflectDamageSource) throws ClassNotFoundException {
        this(base, reflectDamageSource, Class.forName(base.nmsPackageName + ".Entity"));
    }

    public ReflectDamageSources(ReflectBase base, ReflectDamageSource reflectDamageSource, Class<?> nmsEntityClass) throws ClassNotFoundException {
        nmsClass = Class.forName("net.minecraft.world.damagesource.DamageSources");
        
        nmsfall = ReflectionUtil.getMethodNoArgs(nmsClass, "k", reflectDamageSource.nmsClass);
        // 1.19 Entity.damageSources()
        nmsDamageSources = ReflectionUtil.getMethodNoArgs(nmsEntityClass, "dG", nmsClass);
        // 1.20
        if (nmsDamageSources == null) {
            nmsDamageSources = ReflectionUtil.getMethodNoArgs(nmsEntityClass, "dJ", nmsClass);
        }
        // 1.20.2
        if (nmsDamageSources == null) {
            nmsDamageSources = ReflectionUtil.getMethodNoArgs(nmsEntityClass, "dM", nmsClass);
        }
        // 1.20.4
        if (nmsDamageSources == null) {
            nmsDamageSources = ReflectionUtil.getMethodNoArgs(nmsEntityClass, "dN", nmsClass);
        }
        // 1.20.5-1.20.6
        if (nmsDamageSources == null) {
            nmsDamageSources = ReflectionUtil.getMethodNoArgs(nmsEntityClass, "dQ", nmsClass);
        }
        // 1.21
        // 1.21-1.21.11 nmsfall = l
        if (nmsDamageSources == null) {
            nmsDamageSources = ReflectionUtil.getMethodNoArgs(nmsEntityClass, "dP", nmsClass);
            nmsfall = ReflectionUtil.getMethodNoArgs(nmsClass, "l", reflectDamageSource.nmsClass);
        }
        // 1.21.2-1.21.3
        if (nmsDamageSources == null) {
            nmsDamageSources = ReflectionUtil.getMethodNoArgs(nmsEntityClass, "dX", nmsClass);
        }
        // 1.21.4-1.21.5
        if (nmsDamageSources == null) {
            nmsDamageSources = ReflectionUtil.getMethodNoArgs(nmsEntityClass, "dW", nmsClass);
        }
        // 1.21.8 and possibly earlier down to .6
        if (nmsDamageSources == null) {
            nmsDamageSources = ReflectionUtil.getMethodNoArgs(nmsEntityClass, "ea", nmsClass);
        }
        // 1.21.9-1.21.10
        if (nmsDamageSources == null) {
            nmsDamageSources = ReflectionUtil.getMethodNoArgs(nmsEntityClass, "ei", nmsClass);
        }
        // 1.21.11
        if (nmsDamageSources == null) {
            nmsDamageSources = ReflectionUtil.getMethodNoArgs(nmsEntityClass, "en", nmsClass);
        }
        if (nmsDamageSources == null) {
            nmsDamageSources = ReflectionUtil.getMethodNoArgs(nmsEntityClass, "damageSources", nmsClass);
            nmsfall = ReflectionUtil.getMethodNoArgs(nmsClass, "fall", reflectDamageSource.nmsClass);
        }
    }

    public Object getDamageSource(Object handle) {
        if (nmsDamageSources == null || nmsfall == null) return null;
        Object damageSources = ReflectionUtil.invokeMethodNoArgs(nmsDamageSources, handle);
        return ReflectionUtil.invokeMethodNoArgs(nmsfall, damageSources);
    }
}
