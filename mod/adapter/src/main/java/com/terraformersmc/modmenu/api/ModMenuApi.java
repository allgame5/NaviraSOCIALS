package com.terraformersmc.modmenu.api;

import java.util.Map;

/** Nur zum Kompilieren, kommt nicht mit in die Jar. Zur Laufzeit gilt die Klasse aus Mod Menu selbst. */
public interface ModMenuApi {
	default ConfigScreenFactory<?> getModConfigScreenFactory() {
		return parent -> null;
	}

	default Map<String, ConfigScreenFactory<?>> getProvidedConfigScreenFactories() {
		return Map.of();
	}
}
