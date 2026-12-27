package eu.codeflash.navirasocials.core;

/** Ein gekoppeltes Gerät. here: Von diesem Gerät kommt die aktuelle Verbindung. */
public record Device(String id, String name, boolean here) {}
