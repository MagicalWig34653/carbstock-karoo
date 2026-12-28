# Entscheidungen

| Datum | Entscheidung | Grund |
|---|---|---|
| 28.12.2026 | Eigenes öffentliches Repo unter AGPLv3; Paketname `de.linolaske.carbstock.karoo` und eigener Signaturschlüssel ab der ersten Testversion | Entscheidung des Maintainers. Die spätere App muss als Update über die Testversion installierbar sein; beides ist danach nicht mehr änderbar |
| 28.12.2026 | Trinkfrage als eigenes Fenster (unteres Drittel, 10 s), eigener Task; die vier Tasten werden dort verschluckt, auch in der ersten Sekunde ohne Wirkung | So bleibt die Fahrtseite sichtbar; ob Pause und Runde wirklich ausbleiben, ist die wichtigste Probe am Gerät |
| 28.12.2026 | Nach einer Antwort per Taste schließt die Frage erst beim Loslassen (spätestens nach 1,5 s) | Sonst käme das Loslassen auf der Fahrtseite an, wo dieselbe Taste pausiert oder eine Runde markiert |
| 28.12.2026 | „Über anderen Apps“ ist als Berechtigung dabei, wird aber nur von Hand erlaubt | Im Emulator (Android 12) prüft der Release-Lauf, ob die Frage ohne sie aus dem Hintergrund aufgehen darf. Zweiter Weg, ohne dafür ein neues Release zu brauchen |
| 28.12.2026 | „In der Fahrt von selbst fragen“ ist in der Testversion ab Werk **aus** | Eine Testversion soll auf einer echten Fahrt nichts von selbst öffnen. In der späteren App ist die Frage an und abschaltbar |
| 28.12.2026 | „Kurz vor einem Abbiegen“ = weniger als 200 m, „im Stand“ = unter 1 m/s; ohne Werte wird gefragt | Voreinstellungen zum Ausprobieren, änderbar |
| 28.12.2026 | **Strom sparen, gilt schon für die Test-App** (Regeln: CarbStock `docs/konzept-karoo.md`, Abschnitt 7.1): kein eigener Sekundentakt; Datenströme nur während einer Fahrt oder bei offener Seite, nach der Fahrt abgemeldet; gezeichnet wird nur bei Änderung, keine Animationen; keine Wachhalte-Sperre, kein eigenes GPS, kein Bluetooth; Netz nur bei offener Seite und nie in der Fahrt; gespeichert wird nur bei einem Ereignis. Ziel: höchstens 0,5 % Akku je Stunde, Grenze 1 %; gemessen wird am echten Karoo, vorher gibt es keine Aussage über den Verbrauch | Vorgabe des Maintainers |
| 28.12.2026 | Drei Fragen aus 7.1 als Proben: Hinweis nach 2 Minuten bei dunklem Bildschirm; Zahl der Werte je Datenstrom am Ende jeder Fahrt; „Feld angemeldet/abgemeldet“ beim Seitenwechsel. Drosseln lässt karoo-ext 1.1.10 nicht zu: ein Abo nennt nur die Art des Stroms | Am Gerät zu klären, bevor die Fahrtfunktionen gebaut werden |
| 28.12.2026 | Noch keine Kopie der gemeinsamen Testfälle | Die Fälle entstehen erst mit dem Rechenkern in CarbStockCore; die Kopie mit Abgleich kommt mit dem Datenfeld |
| 28.12.2026 | Die Hotspot-Probe ist eine HTTP-Antwortzeile auf Port 8737, nur solange die Seite offen ist | Prüft allein die Erreichbarkeit; die spätere Übertragung ist verschlüsselt und gekoppelt |
