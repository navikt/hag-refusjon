package no.nav.helsearbeidsgiver.virksomhet

import no.nav.helsearbeidsgiver.brreg.BrregClient
import no.nav.helsearbeidsgiver.brreg.OrgErSlettetException
import no.nav.helsearbeidsgiver.utils.wrapper.Orgnr
import java.io.IOException

interface VirksomhetsnavnKlient {
    suspend fun hentVirksomhetsnavn(orgnr: Orgnr): String
}

class BrregVirksomhetsnavnKlient(
    private val brregClient: BrregClient,
) : VirksomhetsnavnKlient {
    override suspend fun hentVirksomhetsnavn(orgnr: Orgnr): String =
        brregClient.hentOrganisasjonNavnEllerKastExceptionHvisSlettet(orgnr.verdi)
}

// Ikke alle testorganisasjoner finnes i Brreg sitt testmiljø, så i dev brukes et fallback-navn når Brreg ikke har treff.
class VirksomhetsnavnKlientMedFallback(
    private val opprinneligKlient: VirksomhetsnavnKlient,
    private val fallback: String = UKJENT_VIRKSOMHETSNAVN,
) : VirksomhetsnavnKlient {
    override suspend fun hentVirksomhetsnavn(orgnr: Orgnr): String =
        try {
            throw OrgErSlettetException(orgnr.verdi)
            // opprinneligKlient.hentVirksomhetsnavn(orgnr)
        } catch (_: IOException) {
            // OBS: Dette gjør at vi i dev strengt tatt svelger http server- og klient-feil og behandler dette likt som at orgnr ikke finnes
            fallback
        }

    companion object {
        const val UKJENT_VIRKSOMHETSNAVN = "UKJENT VIRKSOMHET"
    }
}
