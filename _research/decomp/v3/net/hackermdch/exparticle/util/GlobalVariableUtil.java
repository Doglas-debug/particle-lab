/*
 * Decompiled with CFR 0.152.
 * 
 * Could not load the following classes:
 *  org.joml.Quaterniond
 */
package net.hackermdch.exparticle.util;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.hackermdch.exparticle.util.ICacheAble;
import org.joml.Quaterniond;

public class GlobalVariableUtil {
    private static final Map<String, Var> vars = new HashMap<String, Var>();
    private static final Map<String, List<ICacheAble>> handlers = new HashMap<String, List<ICacheAble>>();

    private static void update(String name) {
        if (handlers.containsKey(name)) {
            handlers.remove(name).forEach(ICacheAble::invalid);
        }
    }

    public static void define(String name, Type type, Object value) {
        Var v = new Var(type);
        switch (type.ordinal()) {
            case 0: {
                throw new IllegalArgumentException();
            }
            case 1: {
                v.intValue = (Integer)value;
                break;
            }
            case 2: {
                v.doubleValue = (Double)value;
                break;
            }
            case 3: {
                v.quaternion = (Quaterniond)value;
            }
        }
        vars.put(name, v);
        GlobalVariableUtil.update(name);
    }

    public static void undefine(String name) {
        vars.remove(name);
        GlobalVariableUtil.update(name);
    }

    public static void handle(String name, ICacheAble c) {
        handlers.putIfAbsent(name, new ArrayList());
        List<ICacheAble> list = handlers.get(name);
        list.add(c);
    }

    public static Type find(String name) {
        Var var = vars.get(name);
        if (var instanceof Var) {
            Var v = var;
            return v.type;
        }
        return Type.Undefined;
    }

    public static int getInt(String name) {
        Var var = vars.get(name);
        if (var instanceof Var) {
            Var v = var;
            return v.intValue;
        }
        return 0;
    }

    public static double getDouble(String name) {
        Var var = vars.get(name);
        if (var instanceof Var) {
            Var v = var;
            return v.doubleValue;
        }
        return 0.0;
    }

    public static Quaterniond getQuaternion(String name) {
        Var var = vars.get(name);
        if (var instanceof Var) {
            Var v = var;
            return v.quaternion;
        }
        return new Quaterniond();
    }

    public static void setInt(int value, String name) {
        Var var = vars.get(name);
        if (var instanceof Var) {
            Var v = var;
            v.intValue = value;
        }
    }

    public static void setDouble(double value, String name) {
        Var var = vars.get(name);
        if (var instanceof Var) {
            Var v = var;
            v.doubleValue = value;
        }
    }

    public static void setQuaternion(Quaterniond q, String name) {
        Var var = vars.get(name);
        if (var instanceof Var) {
            Var v = var;
            v.quaternion = q;
        }
    }

    public static String peek(String name) {
        Var var = vars.get(name);
        if (var instanceof Var) {
            Var v = var;
            return switch (v.type.ordinal()) {
                case 1 -> Integer.toString(v.intValue);
                case 2 -> Double.toString(v.doubleValue);
                case 3 -> String.format("(%f, %f, %f, %f)", v.quaternion.x, v.quaternion.y, v.quaternion.z, v.quaternion.w);
                default -> "null";
            };
        }
        return "null";
    }

    public static class Var {
        public final Type type;
        public int intValue;
        public double doubleValue;
        public Quaterniond quaternion;

        public Var(Type type) {
            this.type = type;
        }
    }

    public static enum Type {
        Undefined,
        Integer,
        Double,
        Quaternion;

    }
}

