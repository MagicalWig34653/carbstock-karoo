# CarbStock für den Karoo

Erweiterung für den Fahrradcomputer **Hammerhead Karoo 3**: der Essensplan von
[CarbStock](https://github.com/MagicalWig34653/CarbStock) am Lenker.

**Stand: Testversion.** Der Plan ist vorerst ein mitgelieferter Beispielplan; die Übertragung vom iPhone folgt.

- **Sechs Datenfelder** für die Fahrtseiten: „Als Nächstes“, „Nur Essen“, „Nur Trinken“, „Carbs“, „Natrium“ und „Plan“,
  in jeder Feldgröße, hell und dunkel.
- **Bestätigen und tauschen** per Antippen: gegessen, getrunken, später, auslassen, aus der Reserve, Flaschenstand.
- **Hinweis und Frage**, wenn etwas fällig ist, und nach der Fahrt ein Text für die Beschreibung.

Was am Gerät zu prüfen ist, steht in [docs/pruefliste.md](docs/pruefliste.md).

<table><tr>
<td><img src="docs/images/fields.png" width="240" alt="Datenfelder auf einer Fahrtseite: Jetzt trinken, Jetzt ein Gel, darunter Carbs und Natrium"><br>Die Datenfelder (Emulator, Fahrtseite nachgebildet)</td>
<td><img src="docs/images/question.png" width="240" alt="Die Trinkfrage im unteren Drittel über der Fahrtseite: 2 Schlucke, Tasten minus, plus, Nein und Ja"><br>Die Trinkfrage</td>
<td><img src="docs/images/page.png" width="240" alt="Die Seite der App mit der Einrichtung: Erlaubnis Über anderen Apps"><br>Die Einrichtung in der App</td>
</tr></table>

## Installieren

1. Direkter Link zur neuesten APK:
   <https://github.com/MagicalWig34653/carbstock-karoo/releases/latest/download/carbstock.apk>
2. Am iPhone den Link zur APK mit der Hammerhead Companion App teilen und am Karoo bestätigen, oder per USB:
   `adb install carbstock.apk`.
3. App „CarbStock“ öffnen und unter „Einrichtung“ die Erlaubnis „Über anderen Apps“ geben, damit sie in der Fahrt von
   selbst fragen darf.

Die SHA-256-Summe jeder Datei steht in `SHA256SUMS` beim Release. Neue Versionen bietet der Karoo bei den Erweiterungen an,
die App nennt sie oben auf ihrer Seite.

## Was die App darf und was sie sendet

- Ins Internet geht sie nur für die Frage nach einer neuen Version bei GitHub (abschaltbar), ohne Angaben über dich.
- 5 Minuten lang, nachdem man ihre Seite geöffnet hat, und nie während einer Fahrt, beantwortet sie im lokalen Netz auf
  Port 8737 jeden Aufruf mit einer festen Zeile („CarbStock Karoo erreicht.“). Das ist die Probe für den Hotspot.
- „Über anderen Apps“ braucht sie, damit die Frage während der Fahrt von selbst aufgehen darf; man erlaubt es von Hand.
  Ohne die Erlaubnis kommt ein Hinweis, und man tippt auf ein CarbStock-Feld.
- Plan, Einträge der Fahrt und Protokoll bleiben auf dem Karoo. Standort und Leistungswerte speichert die App nicht.

## Selbst bauen

Gebraucht werden JDK 25, das Android-SDK (Plattform 35) und eine GitHub-Anmeldung mit dem Recht `read:packages`, denn
[karoo-ext](https://github.com/hammerheadnav/karoo-ext) liegt auf GitHub Packages: entweder `GITHUB_TOKEN` setzen oder
`gh auth login` benutzen.

```
./gradlew :core:test            # Rechenregeln, gemeinsame Testfälle, Trinkfrage
tools/avd.sh && tools/e2e.sh    # die ganze App im Emulator, hell und dunkel
tools/release.sh build          # unsignierte Release-APK
```

Ein Release entsteht durch ein Versions-Tag (`v0.2`): Der Workflow testet, baut, signiert, probiert die APK als Update über
die vorige und veröffentlicht sie.

## Lizenz

AGPL-3.0-or-later, siehe [LICENSE](LICENSE).
