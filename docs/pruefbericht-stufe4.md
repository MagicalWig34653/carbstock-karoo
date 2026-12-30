# Durchsicht und Stromprüfung von Stufe 4 (30.12.2026)

Geprüft von jemandem, der die Stufe nicht gebaut hat, gegen CarbStock `docs/konzept-karoo.md`, Abschnitt 7.1. Gelesen wurden
der App-Code und die Fahrt- und Feldlogik in `core`. **Über den Verbrauch gibt es keine Aussage**, bis am echten Karoo
gemessen ist (je 60 Minuten mit und ohne App).

## Stromregeln, im Code geprüft

| Regel | Ergebnis |
|---|---|
| Kein eigener Sekundentakt | erfüllt; nur die offene Trinkfrage zählt 10 Sekunden lang herunter |
| Nur die nötigen Datenströme, nach der Fahrt abgemeldet, ohne Plan nichts | ein Fehler behoben (unten), ein Punkt offen (O1) |
| Zeichnen nur bei geändertem Inhalt, nie bei dunklem Bildschirm | erfüllt; ein neu angemeldetes Feld bekommt immer ein erstes Bild |
| Keine Wachhalte-Sperre, kein eigenes GPS, kein Bluetooth | erfüllt |
| Netz nur bei offener Seite, nie in der Fahrt | erfüllt ab 0.6 (Update-Suche, Hotspot-Probe), siehe unten |
| Speichern nur bei Ereignissen | erfüllt, siehe O3 |

**Behoben:** Tempo und Abstand zum Abbiegen liefen die ganze Fahrt mit, auch ohne die Erlaubnis „Über anderen Apps“, mit der
die Frage erst aufgehen kann. Der Test `onlyTheStreamsThePlanNeedsAndNoneAfterTheRide` war vorher rot.

**Behoben in 0.6** (Fund der Abnahme): „Jetzt suchen“ ging auch während der Fahrt ins Netz. Der Knopf ist in der Fahrt jetzt
ausgegraut, und die Suche selbst lehnt ab. Der Test `duringARideNothingSearchesForANewVersion` war vorher rot.

## Offen

- **O1** Mit der Erlaubnis laufen Tempo und Abbiegen weiter die ganze Fahrt, gebraucht werden sie nur, wenn ein Posten fällig
  ist. Vorschlag: erst kurz vorher abonnieren. Nach der Messung entscheiden.
- **O2** Der Zähler „Aufwachen“ zählt nur die Berechnungen, nicht die Lieferungen der Datenströme. Der 4-Stunden-Test speist nur
  die Fahrzeit ein. Die Obergrenzen decken die Datenströme also nicht ab.
- **O3** Jedes An- und Abmelden eines Feldes (Seitenwechsel) schreibt das Protokoll neu (bis 200 Zeilen).
- **C1** Das Fahrtprotokoll wird direkt überschrieben. Bricht das Schreiben ab, liest die App ein leeres Protokoll, und der
  nächste Tipp überschreibt die Datei.
- **C2** Nach einem Neustart der App mitten in der Fahrt kommen Hinweis und Frage zu fälligen Posten noch einmal.
- **C3** Die Hotspot-Probe öffnet bei jedem Besuch der App-Seite (nie in der Fahrt, höchstens 5 Minuten) Port 8737 mit einer
  festen Antwort. Gehört mit Stufe 5 weg.
- **C4** `ELAPSED_TIME` wird als Millisekunden angenommen. Stimmt das nicht, zählen die Felder falsch (Prüfzeile S2).
