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
| 29.12.2026 | „In der Fahrt von selbst fragen“ ist ab Werk **an** (ersetzt die Entscheidung vom 28.12. für die Testversion) und wirkt nur mit geladenem Plan und der Erlaubnis „Über anderen Apps“ | So steht es im Konzept für die App mit Plan; die Frage ging am Karoo von selbst auf |
| 29.12.2026 | Jeder fällige Posten wird einmal gefragt, Essen vor Trinken. „Nein“ heißt ausgelassen, keine Antwort heißt offen, „Später“ verschiebt um 10 Minuten | Trinken kommt ohnehin wieder; nichts wird ohne Antwort gezählt |
| 29.12.2026 | Jeder fällige Posten bekommt genau einmal einen Hinweis, auch wenn ein Datenfeld sichtbar ist | Die App weiß nicht, welche Fahrtseite gerade zu sehen ist |
| 29.12.2026 | Ein verpasster Trink-Zeitpunkt verfällt, sobald der nächste fällig ist; der Hinweis „Nur Wasser“ nach 5 Minuten | Sonst stauen sich unbeantwortete Erinnerungen |
| 29.12.2026 | Trink-Zeitpunkte leitet der Karoo nur ab, wenn der Plan selbst keine enthält | Der Plan vom Telefon hat Vorrang |
| 29.12.2026 | Orte auf der Route werden in km gezeigt und nur zur vollen Fahrminute neu gerechnet (bis zu 60 s Nachlauf) | Strom: höchstens ein Bild je Feld und Minute |
| 29.12.2026 | Route „passt nicht“, wenn die Länge um mehr als 5 % abweicht oder sie rückwärts gefahren wird; dann läuft der Plan nach Fahrzeit, mit einem Hinweis | karoo-ext nennt nur Länge und Richtung |
| 29.12.2026 | Protokollarten „verschoben“ und „getauscht“ kommen neu hinzu (CarbStockCore kennt sie noch nicht) | Nötig für „Später“ und „Tauschen“; für die Übertragung in Stufe 5 nachzuziehen |
| 29.12.2026 | Die Fahrzeit (`ELAPSED_TIME`) wird als Millisekunden gelesen | Annahme; am Gerät mit Prüfzeile S2 zu bestätigen |
| 29.12.2026 | Bis zur Übertragung vom Telefon (Stufe 5) kommt der Plan als Beispielplan im Planformat v1 aus der App; eine laufende Fahrt behält ihren Plan | Auftrag Stufe 4 |
| 29.12.2026 | Das Carbs-Soll bleibt das ursprünglich geplante; „je Stunde“ ab Fahrminute 30; der volle Balken ist die ganze Fahrt | Verschieben oder Auslassen soll das Ziel nicht schönen |
| 29.12.2026 | Gemeinsame Testfälle als Kopie in `core/src/test/resources/carbstock-fixtures`, Quell-Commit in `SOURCE`; die CI vergleicht (`tools/check-fixtures.sh`) | Kotlin und Swift müssen gleich rechnen |
| 29.12.2026 | Die Fahrminute wird nur beim Pausieren und Beenden gespeichert, nicht jede Minute; nach einem Absturz gilt die Minute des letzten Protokolleintrags oder die zuletzt gespeicherte | Konzept 7.1: kein Schreiben ohne Ereignis; die Fahrzeit liefert der Karoo gleich wieder |
| 29.12.2026 | „Frage zurückgehalten“ steht je Posten nur einmal im Protokoll | Sonst schreibt das Stehen an der Ampel jede Minute |
| 29.12.2026 | Kleinste Schrift in den Feldern 11 dp; lange Namen brechen um, statt mit „…“ zu enden. Reicht auch das nicht, zeigt die Plan-Liste nur Zeichen und Zeit | In der Fahrt lesbar, nichts halb Gelesenes |
| 29.12.2026 | Wer ein Feld antippt, sieht dessen Posten auf der Seite zuerst | Ein Tipp, dann bestätigen |
| 29.12.2026 | Das Gel ist der Beutel aus dem abgenommenen Entwurf; der Flaschenstand hat immer eine dunkle Linie an der Oberfläche, der Balken ist im Hellen dunkel-bernstein | Vom Fläschchen unterscheidbar; Kontrast mindestens 3 : 1 |
| 30.12.2026 | Tempo und Abstand zum Abbiegen werden in der Fahrt nur abonniert, wenn die Erlaubnis „Über anderen Apps“ da ist | Ohne sie geht die Frage nie von selbst auf, die Werte wären nur Stromverbrauch (Befund der Durchsicht von Stufe 4) |
