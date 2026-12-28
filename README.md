# CarbStock für den Karoo

Erweiterung für den Fahrradcomputer **Hammerhead Karoo 3**: der Essensplan von
[CarbStock](https://github.com/MagicalWig34653/CarbStock) am Lenker.

**Stand: Testversion.** Sie zeigt noch keinen Plan, sondern probiert am Gerät aus, was die spätere App braucht: die
Trinkfrage mit den Tasten des Karoo, das Datenfeld, Hinweise, Punkte auf der Karte, die Zwischenablage, ein paar Werte des
Karoo, den Hotspot des iPhones und die Updates. Was zu probieren ist, steht in [docs/pruefliste.md](docs/pruefliste.md).

<table><tr>
<td><img src="docs/images/question.png" width="240" alt="Die Trinkfrage im unteren Drittel über der Fahrtseite: 2 Schlucke, Tasten minus, plus, Nein und Ja"><br>Die Trinkfrage (Emulator, Fahrtseite nachgebildet)</td>
<td><img src="docs/images/page.png" width="240" alt="Die Seite der Test-App mit der ersten Probe: Trinkfrage und Tasten"><br>Die Proben in der App</td>
</tr></table>

## Installieren

1. `carbstock.apk` aus dem [neuesten Release](https://github.com/MagicalWig34653/carbstock-karoo/releases/latest) laden.
   Wer die Prüfliste durchgeht, nimmt stattdessen die dort genannte Version, damit sich das Update prüfen lässt.
2. Am iPhone den Link zur APK mit der Hammerhead Companion App teilen und am Karoo bestätigen, oder per USB:
   `adb install carbstock.apk`.
3. App „CarbStock“ öffnen.

Die SHA-256-Summe jeder Datei steht in `SHA256SUMS` beim Release. Neue Versionen bietet der Karoo bei den Erweiterungen an,
die App nennt sie oben auf ihrer Seite.

## Was die App darf und was sie sendet

- Ins Internet geht sie nur für die Frage nach einer neuen Version bei GitHub (abschaltbar), ohne Angaben über dich.
- 5 Minuten lang, nachdem man ihre Seite geöffnet hat, und nie während einer Fahrt, beantwortet sie im lokalen Netz auf
  Port 8737 jeden Aufruf mit einer festen Zeile („CarbStock Karoo erreicht.“). Das ist die Probe für den Hotspot.
- „Über anderen Apps“ braucht sie nur, falls die Trinkfrage sonst nicht von selbst aufgehen darf; man erlaubt es von Hand.
- Das Protokoll der Proben bleibt auf dem Karoo. Fahrten, Standort und Leistungswerte speichert die App nicht.

## Selbst bauen

Gebraucht werden JDK 25, das Android-SDK (Plattform 35) und eine GitHub-Anmeldung mit dem Recht `read:packages`, denn
[karoo-ext](https://github.com/hammerheadnav/karoo-ext) liegt auf GitHub Packages: entweder `GITHUB_TOKEN` setzen oder
`gh auth login` benutzen.

```
./gradlew :core:test            # Regeln der Trinkfrage, Update-Angaben
tools/avd.sh && tools/e2e.sh    # alle Proben im Emulator, hell und dunkel
tools/release.sh build          # unsignierte Release-APK
```

Ein Release entsteht durch ein Versions-Tag (`v0.2`): Der Workflow testet, baut, signiert, probiert die APK als Update über
die vorige und veröffentlicht sie.

## Lizenz

AGPL-3.0-or-later, siehe [LICENSE](LICENSE).
