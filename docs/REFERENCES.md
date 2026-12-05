# References

Other projects that use the same public sources as TrasportaMi, kept here as pointers for
*what* the sources offer and how they behave. **Their code is not to be used in TrasportaMi**:
not copied, translated or adapted, whatever their licence. We read them only to learn facts
(an endpoint's address, a parameter it takes, what a field means), then write our own code.
The facts below were found in them or by trying the sources directly; none of it is official
documentation.

## ATM (Milan)

| Project | What it is | What it showed us |
|---|---|---|
| [moebiusmania/atmmi-info-ui](https://github.com/moebiusmania/atmmi-info-ui) | Go web dashboard | ATM's homepage carries the metro status table (`#StatusLinee`), the planned service changes (InfoTraffico, `div.news-item`) and "ATM informa" news; `alert.atm.it/it` is the notice board as JSON; GiroMilano's `tpl/atm/sm` has metro status per direction. Sends no language and no stop notices. |
| [JanOstrowka/atm-milano](https://github.com/JanOstrowka/atm-milano) | Home Assistant integration | Live waits from GiroMilano's `geodata/pois/stops/{code}` (it worked for us when plain requests didn't: our first evidence that the endpoint was usable). |
| [frenck/atm-milano](https://github.com/frenck/atm-milano) | Home Assistant (HACS) integration | Another client of the same live-wait endpoint. |
| [acifani/aspettami-bot](https://github.com/acifani/aspettami-bot) | Telegram bot | Stop search via `tpl/stops/search/{query}`; stop data via `geodata/pois/{code}?lang=it`, so the API takes a language parameter. |
| [CastFX/catch-next-bus-ATM](https://github.com/CastFX/catch-next-bus-ATM) | Cloudflare Workers backend | `geodata/pois/{stop}?lang=it`; timetables via `tpl/stops/{code}/timetable/line/{line}/dir/{dir}`; a `linesummary` link per stop. |
| [RiccardoSilvestri/AtTheMoment](https://github.com/RiccardoSilvestri/AtTheMoment) | Android app | Metro status as `tpl/atm/it` (language in the path); nearby lines via `tpl/journeyPatterns/nearest?radius=…&Point.X=…&Point.Y=…`. |
| [bwlt/atm](https://github.com/bwlt/atm) | GraphQL server | Line routes via `tpl/journeyPatterns/{id}`. |
| [MasterCruelty/robbot](https://github.com/MasterCruelty/robbot), [mamob07/atm-orari-deploy-script](https://github.com/mamob07/atm-orari-deploy-script) | Bot, web app | More clients of the stop endpoint (all with Italian `Accept-Language`). |
| [Alberto-Pini-Polimi/ISB_ATM-scraper](https://github.com/Alberto-Pini-Polimi/ISB_ATM-scraper) | Scraper | Hourly monitor of metro lifts and escalators: a possible source for accessibility. |

GiroMilano's API is `https://giromilano.atm.it/proxy.tpportal/api/tpPortal/…`, behind Akamai
bot protection: it answers browsers (TrasportaMi asks through the system WebView, from inside
GiroMilano's own page) and refuses plain requests and datacenter addresses.

Plain requests work for:
- `https://www.atm.it/it/Pagine/default.aspx` (English: `/en/Pages/default.aspx`): metro status
  table and the newest few planned changes.
- `https://www.atm.it/it/ViaggiaConNoi/InfoTraffico/Pagine/default2.aspx` (English:
  `/en/ViaggiaConNoi/InfoTraffico/Pages/default2.aspx`, fewer articles): every planned change,
  untruncated titles. Each article's text is in `#atm-article-body`, some with an "English" link.
- `https://alert.atm.it/it` (English: `/en`): the notice board, JSON with HTML in `alert_text`.

What the notices survey (Diagnostics, debug builds only) found on 3 December 2026, asking ~60
stops that between them serve all 165 ATM bus and tram lines:
- All 65 distinct GiroMilano line notices (`TrafficBulletins`) were InfoTraffico articles, with
  the same text; 4 of them had a different title on one side (ATM retitling, e.g. "Linee 4, 7 e
  86: cambia servizio" against "Linea 86: cambia servizio").
- 61 of the 74 articles naming surveyed lines were among GiroMilano's notices at the stop asked:
  the rest were night lines, retitled ones, or articles not attached at that particular stop
  (bus 57's was at another stop of the line), so GiroMilano attaches them by stop, not only by line.
- 6 articles named no bus or tram line: metro (M2, M3, Minimetro), a strike, holidays, a shuttle.
- GiroMilano ignores `?lang=en` (Italian either way) and doesn't answer `geodata/pois/{code}`;
  but a notice's text starts with a link to the article's English version when there is one.
- The InfoTraffico list had 80 articles in Italian and 14 in English.

## Trains

| Project | What it is | What it showed us |
|---|---|---|
| [rglauco/trenirt](https://github.com/rglauco/trenirt) | ViaggiaTreno client | ViaggiaTreno's departures board (`partenze`) and its station codes. |
| [marcobuster/railway-opendata](https://github.com/marcobuster/railway-opendata) | Data collection and notes | How ViaggiaTreno and Trenord data behave over time. |
| [samuele794/Tabellone-Caronte](https://github.com/samuele794/Tabellone-Caronte) | Departure-board clients (RFI, Trenord/FNM) | Other train board sources. |

### Trenord's news

Trenord's website (its line pages, "Stato della linea" and "Avvisi") reads two public JSON lists,
which answer plain requests:
- `https://www.trenord.it/mia/linee/`: every line with its `code` (`S5`, `R13`, `RE_5` for the
  RE5) and its corridor (`direttrice`, `D027`);
- `https://www.trenord.it/mia/direttrici/`: every corridor (`nome`, `descrizione`
  "TREVIGLIO-MILANO-VARESE") with its `news`: `description`, `date`, `severity_code`,
  `severity_description`.

What the website does with them (seen in its scripts, 5 December 2026): an item whose
`severity_description` is `info` is a notice ("Avvisi"); any other is the line's status, read
from `severity_code`: 0–1 "Circolazione regolare", 2 "Circolazione con criticità", 3
"Circolazione con gravi criticità".

What the lists were like on 5 December 2026 (42 corridors, 67 lines, 26 distinct items):
- Italian only (no language parameter or header changes them).
- Punctuation arrives as Windows-1252 bytes taken for Latin-1: apostrophes as U+0092, quotes as
  U+0093/U+0094, dashes as U+0096.
- The same item is repeated on every corridor it concerns (a timetable change on 23, a
  promotional item on all 42).
- Most items end with a link to a PDF listing the trains concerned, often written twice
  ("https://…pdf (https://…pdf?_gl=…)", the second with tracking parameters).
- Items name lines in the text sometimes ("i treni della linea S11"), and trains by number
  ("i treni R 2960 e 1917": "R" is the category there, not line R2).
- The only status that morning was at level 1 (`warning`): an advert for a fair, on all 42
  corridors. The website shows a level-1 status as "Circolazione regolare" with its text, so the
  app leaves level-1 statuses out (unless they mention a strike): notices proper are `info`.
- That afternoon (police checks between Milano Bovisa and Cadorna) there were real disruptions:
  level 3 is `very critical`, level 2 `critical`. Trenord's first line is a headline in capitals
  ("CIRCOLAZIONE RALLENTATA PER LE LINEE S3-S4-R16-RE7-RE51-RE54: …", "LINEA S4"); the lines are
  named in it; cancelled trains are listed one per line, Ferrovienord's with 3-digit numbers
  ("- 859 (MILANO CADORNA 16:32 - SARONNO 17:07) cancellato"); each item ends with a pointer to
  Trenord's own app. An updated item is a new item (new date, new text).

Trenord's per-train pages (`mia/bff/`) are encrypted and not used: trains' delays come from
ViaggiaTreno.

## Open data actually used

These we do use, under their licences (see [NOTICE.md](../NOTICE.md)): ATM/AMAT GTFS (Comune di
Milano, CC BY 4.0) and Trenord GTFS (CC BY 4.0).
