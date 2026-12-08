package no.nav.helsearbeidsgiver.virksomhet

import no.nav.helsearbeidsgiver.brreg.BrregClient
import no.nav.helsearbeidsgiver.utils.wrapper.Orgnr
import java.io.IOException

interface VirksomhetsnavnKlient {
    suspend fun hentVirksomhetsnavn(orgnr: Orgnr): String
}

/**
 * Slettede underenheter returneres av Brreg med `200` og `slettedato`, og gir [no.nav.helsearbeidsgiver.brreg.OrgErSlettetException].
 *
 * Særtilfelle: Underenheter som er fjernet fra Brregs avgivelse (for eksempel av juridiske årsaker) gir `410 Gone`.
 * Det behandles foreløpig som en vanlig feil ([IOException]), så jobben prøves på nytt til den stoppes, og blokkerer da
 * nyere vedtak på samme vedtaksperiode til den er håndtert manuelt.
 */
class BrregVirksomhetsnavnKlient(
    private val brregClient: BrregClient,
) : VirksomhetsnavnKlient {
    override suspend fun hentVirksomhetsnavn(orgnr: Orgnr): String =
        brregClient.hentOrganisasjonNavnEllerKastExceptionHvisSlettet(orgnr.verdi)
}

// Ikke alle testorganisasjoner finnes i Brreg sitt testmiljø, så i dev brukes et fallback-navn når Brreg ikke har treff.
// Fallback serveres tilbake også når kallet mot brreg feiler, så IKKE bruk denne implementasjonen i produksjon
class VirksomhetsnavnKlientMedFallback(
    private val opprinneligKlient: VirksomhetsnavnKlient,
    private val fallback: String = UKJENT_VIRKSOMHETSNAVN,
) : VirksomhetsnavnKlient {
    override suspend fun hentVirksomhetsnavn(orgnr: Orgnr): String =
        try {
            opprinneligKlient.hentVirksomhetsnavn(orgnr)
        } catch (_: IOException) {
            // OBS: Dette gjør at vi i dev strengt tatt svelger http server- og klient-feil og behandler dette likt som at orgnr ikke finnes
            fallback
        }

    companion object {
        const val UKJENT_VIRKSOMHETSNAVN = "UKJENT VIRKSOMHET"
    }
}
