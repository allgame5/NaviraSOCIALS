# NaviraSOZIALS

Freunde, Chat, Bilder und Sprach-Calls direkt in Minecraft – egal, auf welchem Server ihr gerade spielt.

- `mod/` – die Fabric-Mod, eine einzige Jar für Minecraft 1.21 bis 26.4.1
- `server/` – der Server, über den Freunde, Nachrichten, Bilder und Calls laufen

## 1. Server starten

Ein kleiner Server reicht: NaviraSOZIALS ist ein einzelner Node-Prozess mit einer SQLite-Datei. Der meiste Speicherplatz geht für Bilder drauf.

Du brauchst einen Rechner mit Docker, der aus dem Internet auf Port 6466 erreichbar ist.

```
cd server
docker compose up -d --build
```

Beim ersten Start erzeugt der Server seinen eigenen Schlüssel. Die vollständige Adresse für die Mod zeigt:

```
docker compose logs sozials | grep Adresse
```

Sie sieht so aus: `94.75.223.102:6466#YatUN8ZH…`. Der Teil hinter dem `#` ist der Fingerabdruck des Servers. Die Mod verbindet sich nur mit genau diesem Server. Der Fingerabdruck ist nicht geheim.

**Sichere das Docker-Volume `data`.** Geht der Serverschlüssel darin verloren, ändert sich der Fingerabdruck und alle brauchen eine neue Adresse.

## 2. Mod bauen

Lade den ganzen Ordner in ein GitHub-Repo hoch. Unter *Actions* passiert dann von selbst:

1. **Minecraft …** – für jede Versionsgruppe wird ein kleiner Adapter gebaut.
2. **Eine Jar für alle** – Kern und Adapter werden zu einer Datei. Sie liegt beim Lauf unter *Artifacts* als `NaviraSOZIALS`.
3. **Starttest …** – jedes Minecraft wird mit dieser Jar wirklich gestartet und das Fenster geöffnet. Erst wenn das grün ist, läuft die Version sicher.

Scheitert eine Version, enthält die Jar trotzdem alle anderen. Ein Tag wie `v1.3.0` legt ein Release an, wenn alle Starttests grün sind.

Die Adresse deines Servers steht in `mod/gradle.properties` (`default_server`).

## 3. Spielen

Die Jar und die [Fabric API](https://modrinth.com/mod/fabric-api) für die eigene Minecraft-Version in den `mods`-Ordner legen. Alle, die mitmachen, brauchen die Mod. Verschiedene Minecraft-Versionen können miteinander schreiben und telefonieren.

| Taste | Funktion |
|---|---|
| O (ab Minecraft 26.2: K) | Sozials öffnen, bei einem Anruf zum Annehmen |
| N | Im Call stummschalten |
| B | Push-to-Talk (in den Einstellungen einschalten) |

Alle Tasten lassen sich im Fenster unter *Einstellungen → Tasten* ändern, genauso in den Minecraft-Einstellungen. Mit [Mod Menu](https://modrinth.com/mod/modmenu) öffnet das Zahnrad bei NaviraSOZIALS dieselben Einstellungen. Bilder: Bild-Knopf, Kamera-Knopf (letzter Screenshot) oder Datei ins Fenster ziehen.

## Lokal ausprobieren

```
cd server
npm install
TLS=0 npm start
```

Trag dann in den Einstellungen der Mod `localhost:8080` als Serveradresse ein. Für Tests mit mehreren Entwickler-Accounts gibt es `ALLOW_OFFLINE=1`. **Nie öffentlich verwenden**: Damit kann sich jeder als jeder ausgeben.

## Sicherheit

- **Verbindung:** nur TLS 1.3, geprüft über den Fingerabdruck in der Adresse. Unverschlüsselt verbindet sich die Mod nur mit dem eigenen PC.
- **Ende-zu-Ende:** Nachrichten, Bilder und Calls werden auf dem Gerät verschlüsselt (X25519, HKDF-SHA256, AES-256-GCM aus Java). Der Server kann sie nicht lesen.
- **Calls** bekommen jedes Mal neue Schlüssel, die nie gespeichert werden.
- **Chats** nutzen einen dauerhaften Schlüssel pro Gerät, damit der Verlauf lesbar bleibt. Wer diese Datei stiehlt, kann also auch alte Nachrichten lesen.
- **Sicherheitscode:** im Chat über das Menü mit den drei Punkten. Der erste Schlüssel eines Freundes wird automatisch übernommen, erst der Vergleich des Codes beweist, dass niemand dazwischen sitzt.
- **Neuer PC:** Der Schlüssel liegt im Benutzerordner unter `.navirasozials`. Kopierst du den Ordner nicht mit, sind alte Nachrichten nicht mehr lesbar und deine Freunde müssen deinen neuen Schlüssel bestätigen. Gib den Ordner niemandem.
- Die Verschlüsselung wurde automatisch getestet, aber nicht von externen Fachleuten geprüft.

## Gut zu wissen

- **Anmeldung:** läuft über Mojang, wie bei einem normalen Minecraft-Server. Dein Access-Token geht nie an den Sozials-Server.
- **Daten auf dem Server:** Namen, Freundschaften, wer wann wem schreibt oder ihn anruft, dazu Nachrichten und Bilder in verschlüsselter Form (Bilder 30 Tage, `IMAGE_DAYS`). Calls werden nicht gespeichert. Wenn du den Server öffentlich für andere anbietest, brauchst du eine Datenschutzerklärung.
- **Calls:** Es gibt keine Echo-Unterdrückung, also am besten Kopfhörer benutzen. Ein Call braucht etwa 70 kbit/s pro Richtung.
- **Emojis und andere Schriften:** kommen aus der Schrift deines Systems und sind einfarbig.
- **Sicherung:** Alles liegt im Docker-Volume `data`.

Die Akzentfarbe änderst du unter *Einstellungen → Allgemein*.

Die Schrift DM Sans steht unter der SIL Open Font License (`mod/DM-Sans-LICENSE.txt`).

## Aufbau der Mod

- `mod/core` – Oberfläche, Chat, Verschlüsselung und Ton. Kennt Minecraft nicht.
- `mod/adapter` – die Dateien, die den Kern mit Minecraft und Mod Menu verbinden. Unterschiede stehen in Zeilen wie `//#if MC >= 260000`.
- `mod/versions.json` – die unterstützten Versionen. Für eine neue Minecraft-Version kommt hier eine Zeile dazu.
