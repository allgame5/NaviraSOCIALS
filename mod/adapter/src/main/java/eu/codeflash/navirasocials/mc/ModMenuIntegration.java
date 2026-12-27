package eu.codeflash.navirasocials.mc;

import com.terraformersmc.modmenu.api.ConfigScreenFactory;
import com.terraformersmc.modmenu.api.ModMenuApi;

import java.util.Map;

/** Wird nur geladen, wenn Mod Menu installiert ist: Der Zahnrad-Knopf dort öffnet unsere Einstellungen. */
public final class ModMenuIntegration implements ModMenuApi {
	@Override
	public ConfigScreenFactory<?> getModConfigScreenFactory() {
		return parent -> new SocialsScreen(SocialsClient.instance, parent, true);
	}

	/** Der Eintrag in der Liste ist die äußere Mod, diese Klasse steckt aber im Adapter. */
	@Override
	public Map<String, ConfigScreenFactory<?>> getProvidedConfigScreenFactories() {
		return Map.of("navirasocials", getModConfigScreenFactory());
	}
}
