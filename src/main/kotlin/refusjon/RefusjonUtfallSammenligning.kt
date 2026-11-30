package no.nav.helsearbeidsgiver.refusjon

// Brukes for å unngå å sende ut et nytt refusjonsutfall (f.eks. ved revurdering) som er likt det forrige for vedtaksperioden.
fun RefusjonUtfall.erLiktUtfall(annet: RefusjonUtfall): Boolean =
    vedtaksperiodeId == annet.vedtaksperiodeId &&
        sykmeldingId == annet.sykmeldingId &&
        inntektsmeldingIder.toSet() == annet.inntektsmeldingIder.toSet() &&
        fnr == annet.fnr &&
        orgnr == annet.orgnr &&
        fom == annet.fom &&
        tom == annet.tom &&
        daggrupper == annet.daggrupper &&
        refusjonskrav == annet.refusjonskrav &&
        beloepUtbetaltTilArbeidsgiver == annet.beloepUtbetaltTilArbeidsgiver
