# Prüfliste am Karoo

**Zuerst Version 0.1 installieren, nicht die neueste**, damit sich danach das Update prüfen lässt (Zeile 8):
<https://github.com/MagicalWig34653/carbstock-karoo/releases/download/v0.1/carbstock.apk>
Den Link am iPhone mit der Hammerhead Companion App teilen und am Karoo bestätigen.

Keine echte Fahrt nötig. „Testfahrt“ heißt: zu Hause eine Fahrt starten und danach verwerfen.
Oben in der App steht die Version der Karoo-Software, bitte einmal mit melden. Alles, was passiert, schreibt die App unten ins
**Protokoll**; ein Foto davon reicht als Rückmeldung.

| Nr. | Antippen | Das soll passieren | geht / geht nicht |
|---|---|---|---|
| 1a | „Frage jetzt zeigen“, dann die vier Tasten (ab der zweiten Sekunde) | Oben links weniger, oben rechts mehr, unten links „Nein“, unten rechts „Ja“. Im Protokoll steht der Name jeder Taste. | |
| 1b | Testfahrt starten, App öffnen, „Frage in 20 Sekunden zeigen“, zur Fahrtseite wechseln | Die Frage geht von selbst im unteren Drittel auf, darüber bleibt die Fahrtseite sichtbar. | |
| 1c | Dabei „Ja“ (unten rechts), ein zweites Mal „Nein“ (unten links) | **Die Fahrt pausiert nicht und es gibt keine Runde.** Im Protokoll: „Während der Frage: keine Pause, keine Runde“. | |
| 1d | Nur falls 1b nicht ging: „Über anderen Apps erlauben“, dann 1b wiederholen. Gibt es die Einstellung am Karoo nicht, einmal am Rechner: `adb shell appops set de.linolaske.carbstock.karoo SYSTEM_ALERT_WINDOW allow` | Jetzt geht die Frage von selbst auf. Im Emulator ging sie erst mit dieser Erlaubnis auf. | |
| 2 | In der Testfahrt das Feld „CarbStock Test“ auf eine Seite legen und antippen; danach lange drücken | Die Frage geht auf. Langes Drücken öffnet weiter das Menü des Karoo. | |
| 3 | „Hinweis in 20 Sekunden“, zur Karte wechseln | Der Hinweis erscheint auch auf der Karte. | |
| 4 | „3 Punkte zeigen“, Karte öffnen, Punkt „Riegel“ antippen; danach „Punkte entfernen“ | Drei Punkte um dich; im Fenster von „Riegel“ ein Knopf „Gegessen“; nach dem Entfernen sind sie weg. | |
| 5 | Testfahrt beenden und auf der Seite danach in die Beschreibung einfügen | Der Text „Gegessen und getrunken: …“ lässt sich einfügen. | |
| 6 | Testfahrt ohne Leistungsmesser, eine Route laden und verlassen (draußen, wenn es sich ergibt) | „Kalorien“ und „Auf der Route“ zeigen Werte; „Auf der Route“ ändert sich beim Verlassen. | |
| 7 | Karoo mit dem Hotspot des iPhones verbinden, App offen lassen, am iPhone die angezeigte Adresse in Safari öffnen | Am iPhone steht „CarbStock Karoo erreicht.“ | |
| 8 | Nach den Proben: Der Karoo bietet bei den Erweiterungen 0.2 an (die App nennt es oben), annehmen | Das Update läuft durch, Schalter und Protokoll sind noch da. | |

Nicht in dieser App: Wetter über WeatherKit, das prüft die iPhone-App.
