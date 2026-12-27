package eu.codeflash.navirasocials.core;

/** Der angemeldete Minecraft-Account. */
public interface Identity {
	String name();

	/** UUID des Accounts, für den Ordner mit dem Schlüssel. */
	String id();

	/** Meldet sich bei Mojang für diese Server-ID an. Der Access-Token geht dabei nur an Mojang. */
	void joinMojang(String serverId) throws Exception;
}
