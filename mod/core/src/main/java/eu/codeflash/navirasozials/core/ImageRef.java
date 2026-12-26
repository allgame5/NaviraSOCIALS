package eu.codeflash.navirasozials.core;

/** Hochgeladenes Bild; den Schlüssel erfährt nur der Empfänger in der verschlüsselten Nachricht. */
public record ImageRef(String id, String key) {}
