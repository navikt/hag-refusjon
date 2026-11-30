package no.nav.helsearbeidsgiver.refusjon

// Brukes for å unngå å sende ut et nytt refusjonsutfall (f.eks. ved revurdering) som er likt det forrige for vedtaksperioden.
// Feltene som overskrives i copy() inngår ikke i sammenligningen. Nye felter inngår automatisk.
fun RefusjonUtfall.erLiktUtfall(annet: RefusjonUtfall): Boolean =
    this ==
        annet.copy(
            refusjonUtfallId = refusjonUtfallId,
            inntektsmeldingIder = inntektsmeldingIder,
            sykepengegrunnlag = sykepengegrunnlag,
            arbeidstakervedtakFattetTidspunkt = arbeidstakervedtakFattetTidspunkt,
            sykmeldtNavn = sykmeldtNavn,
            arbeidsgiverNavn = arbeidsgiverNavn,
            arbeidstakerVedtakMelding = arbeidstakerVedtakMelding,
            erRevurdering = erRevurdering,
        )
