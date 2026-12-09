# hag-refusjon
Appen skal tilgjengeligjøre informasjon til arbeidsgivere for refusjonskrav for sykepenger

## Slik fungerer appen

Appen leser vedtak om sykepenger fra SAS. Dersom arbeidsgiveren har bedt om refusjon, lager appen et refusjonsutfall med PDF, journalfører det og publiserer det på Kafka. PDF-en lagres i en bøtte, og andre apper kan hente den gjennom et API.

## Rekjøring

Hvert vedtak behandles i en bakgrunnsjobb. Når en jobb stopper etter for mange forsøk, kan den kjøres på nytt. Da må du gjøre dette i tabellen `bakgrunnsjobb`:

- Sett `status` tilbake til `OPPRETTET`.
- Øk `maks_forsoek`, slik at jobben får flere forsøk.
- Sett `kjoeretid` til nå. Ellers kan det ta lang tid før jobben kjører.

I tabellen `arbeidstaker_vedtak` må du sette `status` for vedtaket tilbake til `MOTTATT`.

Rekjøring gjenbruker utfall, PDF og journalpost som allerede er lagret. Feil i lagrede data må derfor ryddes manuelt, eller ved å endre koden slik at rekjøring overskriver PDF-en.

## Kjente begrensninger

- Arbeidsgiveren får ikke beskjed når et vedtak annulleres.
- Appen kjenner bare igjen revurderinger av vedtak den har behandlet selv. På sikt kan dette byttes ut med et nytt revurdering-felt på vedtaket fra SAS.
