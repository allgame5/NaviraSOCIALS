# NaviraSOCIALS

Freunde, Chat, Bilder und Sprach-Calls direkt in Minecraft – egal, auf welchem Server ihr gerade spielt.

- `mod/` – die Fabric-Mod, eine einzige Jar für Minecraft 1.21 bis 26.4.1
- `server/` – der Server, über den Freunde, Nachrichten, Bilder und Calls laufen
Die Website dazu liegt im eigenen Repo [NaviraSOCIALS_web](https://github.com/allgame5/NaviraSOZIALS_web) und läuft auf Vercel.

## 1. Server starten

Ein kleiner Server reicht: NaviraSOCIALS ist ein einzelner Node-Prozess mit einer SQLite-Datei. Der meiste Speicherplatz geht für Bilder drauf.

Du brauchst einen Rechner mit Docker, der aus dem Internet auf Port 6466 erreichbar ist. Für die Website kommen Port 80 und 443 dazu.

```
cd server
docker compose up -d --build --force-recreate
```

Beim ersten Start erzeugt der Server seinen eigenen Schlüssel. Die vollständige Adresse für die Mod zeigt:

```
docker compose logs socials | grep Adresse
```

Sie sieht so aus: `94.75.223.102:6466#YatUN8ZH…`. Der Teil hinter dem `#` ist der Fingerabdruck des Servers. Die Mod verbindet sich nur mit genau diesem Server. Der Fingerabdruck ist nicht geheim.

Dasselbe `docker compose` startet auch Caddy. Das gibt dem Server eine zweite Adresse mit einem Zertifikat, dem jeder Browser traut – die Mod braucht sie nicht, die Website schon. Trag dafür in `server/docker-compose.yml` unter `proxy` deine Adresse bei `DOMAIN` ein und lass sie im DNS auf den Server zeigen. Caddy holt das Zertifikat selbst. Brauchst du die Website nicht, lösch den Abschnitt `proxy` – die Mod läuft genauso weiter.

**Sichere das Docker-Volume `data`.** Geht der Serverschlüssel darin verloren, ändert sich der Fingerabdruck und alle brauchen eine neue Adresse.

## 2. Mod bauen

Lade den ganzen Ordner in ein GitHub-Repo hoch. Unter *Actions* passiert dann von selbst:

1. **Minecraft …** – für jede Versionsgruppe wird ein kleiner Adapter gebaut.
2. **Eine Jar für alle** – Kern und Adapter werden zu einer Datei. Sie liegt beim Lauf unter *Artifacts* als `NaviraSOCIALS`.
3. **Starttest …** – jedes Minecraft wird mit dieser Jar wirklich gestartet und das Fenster geöffnet. Erst wenn das grün ist, läuft die Version sicher.

Scheitert eine Version, enthält die Jar trotzdem alle anderen. Steht auf `main` eine neue `mod_version` in `mod/gradle.properties`, entsteht daraus ein Release, wenn alle Starttests grün sind. Der Text dazu steht in `.github/release-notes.md`.

Die Adresse deines Servers steht in `mod/gradle.properties` (`default_server`).

## 3. Spielen

Die Jar und die [Fabric API](https://modrinth.com/mod/fabric-api) für die eigene Minecraft-Version in den `mods`-Ordner legen. Alle, die mitmachen, brauchen die Mod. Verschiedene Minecraft-Versionen können miteinander schreiben und telefonieren.

| Taste | Funktion |
|---|---|
| O (ab Minecraft 26.2: K) | Socials öffnen, bei einem Anruf zum Annehmen |
| N | Im Call stummschalten |
| B | Push-to-Talk (in den Einstellungen einschalten) |

Alle Tasten lassen sich im Fenster unter *Einstellungen → Tasten* ändern, genauso in den Minecraft-Einstellungen. Mit [Mod Menu](https://modrinth.com/mod/modmenu) öffnet das Zahnrad bei NaviraSOCIALS dieselben Einstellungen. Bilder: Bild-Knopf, Kamera-Knopf (letzter Screenshot) oder Datei ins Fenster ziehen.

## Die Website

Im Repo [NaviraSOCIALS_web](https://github.com/allgame5/NaviraSOZIALS_web) liegt dieselbe Mod als Website: Freunde, Chat, Bilder und Calls im Browser. Sie läuft auf Vercel und ist kein eigenes Konto, sondern ein weiteres Gerät für dasselbe.

Damit der Browser den Server erreicht, braucht es zwei Einträge:

- auf Vercel `VITE_SERVER` = `https://api.socials.codeflash.eu`, also die Adresse aus dem `proxy`-Abschnitt
- hier `WEB_ORIGIN` = die Adresse der Website, zum Beispiel `https://socials.codeflash.eu`

Beides stellst du in `server/.env` ein, dann bleibt die `docker-compose.yml` unverändert:

```
DOMAIN=api.socials.codeflash.eu
WEB_ORIGIN=https://socials.codeflash.eu
```

Ohne `WEB_ORIGIN` lässt der Server keinen Browser heran. Mehrere Adressen trennst du mit Komma, etwa für die Vorschau-Adressen von Vercel.

**So verbindest du sie:**

1. Öffne die Seite. Sie zeigt einen Code aus sechs Zeichen und eine sechsstellige Prüfzahl.
2. Öffne in Minecraft NaviraSOCIALS und geh auf *Einstellungen → Geräte*.
3. Tipp den Code ein. Die Mod fragt nach und zeigt dieselbe Prüfzahl.
4. Stimmen die Zahlen überein, bestätige. Erst dann gibt die Mod ihren Schlüssel weiter.

Danach bleibt der Browser angemeldet. Mod und Website können gleichzeitig online sein; ein Anruf klingelt auf allen Geräten und wird dort angenommen, wo du zuerst drückst.

**Was dabei passiert:** Die Mod verpackt ihren Schlüssel so, dass nur genau dieser Browser ihn öffnen kann. Der Server reicht das Päckchen nur weiter. Deswegen liest der Browser auch deinen alten Verlauf, und für deine Freunde ändert sich der Sicherheitscode nicht.

**Ein Gerät wieder loswerden:** in der Mod unter *Einstellungen → Geräte* auf *Entfernen*, oder im Browser unter *Einstellungen → Von diesem Gerät abmelden*. Der Browser fliegt sofort raus und sein Zugang gilt nicht mehr.

Der Schlüssel liegt im Browser so, dass ihn kein Skript auslesen kann. Trotzdem gilt: An einem fremden Rechner melde dich hinterher ab.

## Lokal ausprobieren

```
cd server
npm install
TLS=0 npm start
```

Trag dann in den Einstellungen der Mod `localhost:8080` als Serveradresse ein. Für Tests mit mehreren Entwickler-Accounts gibt es `ALLOW_OFFLINE=1`. **Nie öffentlich verwenden**: Damit kann sich jeder als jeder ausgeben.

Die Website dazu startest du in ihrem eigenen Repo mit `npm run dev`; sie spricht dann mit dem Server nebenan.

## Sicherheit

- **Verbindung:** nur TLS 1.3, geprüft über den Fingerabdruck in der Adresse. Unverschlüsselt verbindet sich die Mod nur mit dem eigenen PC.
- **Ende-zu-Ende:** Nachrichten, Bilder und Calls werden auf dem Gerät verschlüsselt (X25519, HKDF-SHA256, AES-256-GCM aus Java). Der Server kann sie nicht lesen.
- **Calls** bekommen jedes Mal neue Schlüssel, die nie gespeichert werden.
- **Chats** nutzen einen dauerhaften Schlüssel pro Gerät, damit der Verlauf lesbar bleibt. Wer diese Datei stiehlt, kann also auch alte Nachrichten lesen.
- **Sicherheitscode:** im Chat über das Menü mit den drei Punkten. Der erste Schlüssel eines Freundes wird automatisch übernommen, erst der Vergleich des Codes beweist, dass niemand dazwischen sitzt.
- **Neuer PC:** Der Schlüssel liegt im Benutzerordner unter `.navirasocials`, verschlüsselt mit dem Geräteschlüssel aus `.navira/keys`. Mit Sync im Navira Launcher kommt er von selbst mit. Kopierst du sonst nicht beide Ordner mit, sind alte Nachrichten nicht mehr lesbar und deine Freunde müssen deinen neuen Schlüssel bestätigen. Gib den Ordner niemandem.
- Die Verschlüsselung wurde automatisch getestet, aber nicht von externen Fachleuten geprüft.

## Gut zu wissen

- **Anmeldung:** läuft über Mojang, wie bei einem normalen Minecraft-Server. Dein Access-Token geht nie an den Socials-Server.
- **Daten auf dem Server:** Namen, Freundschaften, wer wann wem schreibt oder ihn anruft, dazu Nachrichten und Bilder in verschlüsselter Form (Bilder 30 Tage, `IMAGE_DAYS`), sowie die Liste der verbundenen Geräte. Calls werden nicht gespeichert. Wenn du den Server öffentlich für andere anbietest, brauchst du eine Datenschutzerklärung.
- **Wer NaviraSOCIALS hat:** Der [Navira Client](https://github.com/allgame5/Navira_Client) ab 1.5.0 zeigt beim Hinzufügen von Freunden nur passende Spieler. Öffnest du dort die Seite „Spieler“ oder siehst jemanden an, fragt die Mod deinen Socials-Server, wer davon NaviraSOCIALS benutzt. Der Server bekommt dafür die UUIDs dieser Spieler und speichert sie nicht. Wer dich blockiert hat, wird nicht angezeigt.
- **Calls:** Es gibt keine Echo-Unterdrückung, also am besten Kopfhörer benutzen. Zwischen zwei Mods ab Version 1.7.0 läuft der Ton in 48 kHz und braucht etwa 220 kbit/s pro Richtung, sonst in 16 kHz mit etwa 70 kbit/s.
- **Emojis und andere Schriften:** kommen aus der Schrift deines Systems und sind einfarbig.
- **Sicherung:** Alles liegt im Docker-Volume `data`.

Das Design änderst du unter *Einstellungen → Allgemein*. Es gilt auch für NaviraMENUS und den Launcher.

Die Schrift Rubik steht unter der SIL Open Font License (`mod/Rubik-LICENSE.txt`).

## Aufbau der Mod

- [NaviraCORE](https://github.com/allgame5/NaviraCORE) – die Core-Mod für Einstellungen, Design und Schlüssel. Der Build holt ihr Release (`core_version` in `mod/gradle.properties`) und packt es in die Jar.
- `mod/core` – Oberfläche, Chat und Ton. Kennt Minecraft nicht.
- `mod/adapter` – die Dateien, die den Kern mit Minecraft und Mod Menu verbinden. Unterschiede stehen in Zeilen wie `//#if MC >= 260000`.
- `mod/versions.json` – die unterstützten Versionen. Für eine neue Minecraft-Version kommt hier eine Zeile dazu.
