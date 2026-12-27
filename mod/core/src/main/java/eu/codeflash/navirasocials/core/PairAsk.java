package eu.codeflash.navirasocials.core;

/**
 * Ein anderes Gerät möchte dieses Konto mitbenutzen, etwa der Browser.
 * check zeigen beide Seiten an: Stimmen die Zahlen überein, sitzt niemand dazwischen.
 */
public record PairAsk(String code, String check, String name, String key) {}
