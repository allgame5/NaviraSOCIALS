package com.terraformersmc.modmenu.api;

import net.minecraft.client.gui.screens.Screen;

/** Nur zum Kompilieren, kommt nicht mit in die Jar. Zur Laufzeit gilt die Klasse aus Mod Menu selbst. */
@FunctionalInterface
public interface ConfigScreenFactory<S extends Screen> {
	S create(Screen parent);
}
