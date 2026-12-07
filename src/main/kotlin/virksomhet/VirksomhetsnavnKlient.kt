package no.nav.helsearbeidsgiver.virksomhet

import no.nav.hag.utils.bakgrunnsjobb.exception.AvbrytJobbException
import no.nav.helsearbeidsgiver.brreg.BrregClient
import no.nav.helsearbeidsgiver.brreg.OrgErSlettetException
import no.nav.helsearbeidsgiver.utils.log.logger
import no.nav.helsearbeidsgiver.utils.wrapper.Orgnr

interface VirksomhetsnavnKlient {
    suspend fun hentVirksomhetsnavn(orgnr: Orgnr): String
}

class BrregVirksomhetsnavnKlient(
    private val brregClient: BrregClient,
) : VirksomhetsnavnKlient {
    override suspend fun hentVirksomhetsnavn(orgnr: Orgnr): String {
        try {
            return brregClient.hentOrganisasjonNavnEllerKastExceptionHvisSlettet(orgnr.verdi)
        } catch (_: OrgErSlettetException) {
            logger().info("Organisasjon ${orgnr.verdi} er slettet, avbryter jobb.")
            throw AvbrytJobbException("${orgnr.verdi} er slettet")
        }
    }
}

// Ikke alle testorganisasjoner finnes i Brreg sitt testmiljø, så i dev brukes et fallback-navn når Brreg ikke har treff.
class VirksomhetsnavnKlientMedFallback(
    private val opprinneligKlient: VirksomhetsnavnKlient,
    private val fallback: String = UKJENT_VIRKSOMHETSNAVN,
) : VirksomhetsnavnKlient {
    override suspend fun hentVirksomhetsnavn(orgnr: Orgnr): String {
        try {
            return opprinneligKlient.hentVirksomhetsnavn(orgnr)
        } catch (_: AvbrytJobbException) {
            return fallback
        }
    }

    companion object {
        const val UKJENT_VIRKSOMHETSNAVN = "UKJENT VIRKSOMHET"
    }
}
