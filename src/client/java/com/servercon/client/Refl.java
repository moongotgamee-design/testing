package com.servercon.client;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

/**
 * Tiny reflection helper. Used for the few game calls that I could not check against
 * the 26.2 code, so a renamed method makes one line show "unknown" instead of breaking the build.
 */
final class Refl {
	private Refl() {
	}

	static Object call(Object target, String name, Object... args) {
		if (target == null) return null;
		try {
			Class<?> c = target.getClass();
			while (c != null) {
				for (Method m : c.getDeclaredMethods()) {
					if (m.getName().equals(name) && m.getParameterCount() == args.length) {
						try {
							m.setAccessible(true);
							return m.invoke(target, args);
						} catch (Exception ignored) {
							// try the next candidate
						}
					}
				}
				c = c.getSuperclass();
			}
			for (Method m : target.getClass().getMethods()) {
				if (m.getName().equals(name) && m.getParameterCount() == args.length) {
					try {
						return m.invoke(target, args);
					} catch (Exception ignored) {
						// try the next candidate
					}
				}
			}
		} catch (Throwable ignored) {
			// fall through
		}
		return null;
	}

	static Object field(Object target, String name) {
		if (target == null) return null;
		try {
			Class<?> c = target.getClass();
			while (c != null) {
				try {
					Field f = c.getDeclaredField(name);
					f.setAccessible(true);
					return f.get(target);
				} catch (NoSuchFieldException ignored) {
					c = c.getSuperclass();
				}
			}
		} catch (Throwable ignored) {
			// fall through
		}
		return null;
	}

	/** Text of a Component (or any object), or null. */
	static String text(Object o) {
		if (o == null) return null;
		if (o instanceof String s) return s;
		Object s = call(o, "getString");
		return s instanceof String str ? str : String.valueOf(o);
	}
}
