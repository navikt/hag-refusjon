package no.nav.helsearbeidsgiver.refusjon

import no.nav.hag.utils.bakgrunnsjobb.exception.AvbrytJobbException
import no.nav.helsearbeidsgiver.arkiv.ArkivService
import no.nav.helsearbeidsgiver.brreg.OrgErSlettetException
import no.nav.helsearbeidsgiver.bucket.BucketStorage
import no.nav.helsearbeidsgiver.kafka.RefusjonProducer
import no.nav.helsearbeidsgiver.person.PdlService
import no.nav.helsearbeidsgiver.refusjonskrav.RefusjonskravService
import no.nav.helsearbeidsgiver.utils.UnleashFeatureToggles
import no.nav.helsearbeidsgiver.utils.genererRefusjonPdf
import no.nav.helsearbeidsgiver.utils.json.toJson
import no.nav.helsearbeidsgiver.utils.json.toPretty
import no.nav.helsearbeidsgiver.utils.log.sikkerLogger
import no.nav.helsearbeidsgiver.virksomhet.VirksomhetsnavnKlient
import org.slf4j.LoggerFactory
import java.util.UUID
import kotlin.uuid.toKotlinUuid

class VedtakService(
    private val bucketStorage: BucketStorage,
    private val refusjonProducer: RefusjonProducer,
    private val virksomhetsnavnKlient: VirksomhetsnavnKlient,
    private val pdlService: PdlService,
    private val arkivService: ArkivService,
    private val refusjonskravService: RefusjonskravService,
    private val refusjonUtfallRepository: RefusjonUtfallRepository,
    private val unleashFeatureToggles: UnleashFeatureToggles,
) {
    private val logger = LoggerFactory.getLogger(VedtakService::class.java)
    private val sikkerLogger = sikkerLogger()

    suspend fun behandle(melding: ArbeidstakerVedtakMelding) {
        sikkerLogger.info(
            "Behandler arbeidstakervedtak med behandlingId ${melding.behandlingId} og vedtaksperiodeId ${melding.vedtaksperiodeId}:\n" +
                melding.toJson(ArbeidstakerVedtakMelding.serializer()).toPretty(),
        )

        validerArbeidstakerVedtak(melding)

        if (!melding.harArbeidsgiverOensketRefusjon) {
            loggArbeidsgiverOenskerIkkeRefusjon(melding)
            return
        }

        val refusjonUtfall =
            refusjonUtfallRepository.hent(melding.behandlingId)
                ?: hentDataOgLagreRefusjonUtfall(melding)
                // Når utfallet er likt forrige journalførte utfall for vedtaksperioden, så vi sender ikke ut et nytt dokument.
                ?: return

        val refusjonUtfallId = refusjonUtfall.refusjonUtfallId

        if (!unleashFeatureToggles.skalJournalfoereOgDistribuereRefusjon(melding.organisasjonsnummer)) {
            sikkerLogger.info(
                "Feature toggle for journalføring og distribusjon er av for orgnr ${melding.organisasjonsnummer}. " +
                    "Hopper over PDF-generering og lagring, arkivering og publisering for refusjonsutfallId $refusjonUtfallId " +
                    "og vedtaksperiodeId ${melding.vedtaksperiodeId}.",
            )
            return
        }

        val pdf =
            try {
                bucketStorage.hentPdf(refusjonUtfallId)?.also {
                    sikkerLogger.info("Fant eksisterende PDF for refusjonsutfall med refusjonsutfallId $refusjonUtfallId.")
                } ?: genererRefusjonPdf(refusjonUtfall.tilRefusjonUtfallPdfData())
                    .also {
                        bucketStorage.lagrePdf(refusjonUtfallId, it)
                        sikkerLogger.info(
                            "Genererte og lagret PDF for refusjonsutfall med refusjonsutfallId $refusjonUtfallId og vedtaksperiodeId ${melding.vedtaksperiodeId}.",
                        )
                    }
            } catch (e: Exception) {
                throw loggOgKast(
                    "Feil ved generering eller lagring av PDF for refusjonsutfall med refusjonUtfallId $refusjonUtfallId og vedtaksperiodeId ${melding.vedtaksperiodeId}.",
                    e,
                )
            }

        val journalpostId =
            refusjonUtfallRepository.hentJournalpostId(refusjonUtfallId) ?: run {
                val opprettetJournalpostId =
                    try {
                        arkivService.arkiver(refusjonUtfall, pdf)
                    } catch (e: Exception) {
                        throw loggOgKast(
                            "Feil ved arkivering av refusjonsutfall med refusjonsutfallId $refusjonUtfallId og vedtaksperiodeId ${melding.vedtaksperiodeId}.",
                            e,
                        )
                    }

                try {
                    refusjonUtfallRepository.lagreJournalpostId(refusjonUtfallId, opprettetJournalpostId)
                } catch (e: Exception) {
                    throw loggOgKast(
                        "Feil ved lagring av journalpostId $opprettetJournalpostId for refusjonsutfall med refusjonsutfallId $refusjonUtfallId og vedtaksperiodeId ${melding.vedtaksperiodeId}.",
                        e,
                    )
                }
                opprettetJournalpostId
            }

        sikkerLogger.info(
            "Refusjonsutfall med refusjonsutfallId $refusjonUtfallId og vedtaksperiodeId ${melding.vedtaksperiodeId} er knyttet til journalpost $journalpostId.",
        )

        try {
            refusjonProducer.send(melding.vedtaksperiodeId, refusjonUtfall)
        } catch (e: Exception) {
            throw loggOgKast(
                "Feil ved publisering av refusjonsutfall med refusjonsutfallId $refusjonUtfallId og vedtaksperiodeId ${melding.vedtaksperiodeId}.",
                e,
            )
        }

        sikkerLogger.info(
            "Publiserte refusjonsutfall med refusjonsutfallId $refusjonUtfallId og vedtaksperiodeId ${melding.vedtaksperiodeId}.",
        )
    }

    private suspend fun hentDataOgLagreRefusjonUtfall(melding: ArbeidstakerVedtakMelding): RefusjonUtfall? {
        val inntektsmeldingIder = melding.hagInntektsmeldingReferanser()
        if (inntektsmeldingIder.size != 1) {
            sikkerLogger.info(
                "Antall inntektsmeldingreferanser for behandlingId {} er {} (vi forventer normalt 1)",
                melding.behandlingId,
                inntektsmeldingIder.size,
            )
        }
        val refusjonskrav = refusjonskravService.hentRefusjonskrav(inntektsmeldingIder)

        val arbeidsgiverNavn =
            try {
                virksomhetsnavnKlient.hentVirksomhetsnavn(melding.organisasjonsnummer)
            } catch (_: OrgErSlettetException) {
                // Logger ikke som feil, og kaster AvbrytJobbException slik at jobben avbrytes uten å prøves på nytt
                sikkerLogger.info(
                    "Virksomhet ${melding.organisasjonsnummer} er slettet i Brreg. Avbryter behandling av vedtak med " +
                        "behandlingId ${melding.behandlingId} og vedtaksperiodeId ${melding.vedtaksperiodeId} " +
                        "uten å lage refusjonsutfall.",
                )
                throw AvbrytJobbException("${melding.organisasjonsnummer} er slettet")
            } catch (e: Exception) {
                throw loggOgKast(
                    "Feil ved henting av virksomhetsnavn for refusjonsutfall med behandlingId ${melding.behandlingId} og vedtaksperiodeId ${melding.vedtaksperiodeId}.",
                    e,
                )
            }

        val sykmeldtNavn =
            try {
                pdlService.hentSykmeldtnavn(melding.foedselsnummer)
                    ?: throw IllegalStateException("Fant ikke sykmeldtnavn.")
            } catch (e: Exception) {
                throw loggOgKast(
                    "Feil ved henting av sykmeldtnavn for refusjonsutfall med behandlingId ${melding.behandlingId} og vedtaksperiodeId ${melding.vedtaksperiodeId}.",
                    e,
                )
            }

        val erRevurdering =
            try {
                refusjonUtfallRepository.finnesForAnnenBehandling(melding.vedtaksperiodeId, melding.behandlingId)
            } catch (e: Exception) {
                throw loggOgKast(
                    "Feil ved oppslag av tidligere refusjonsutfall for behandlingId ${melding.behandlingId} og vedtaksperiodeId ${melding.vedtaksperiodeId}.",
                    e,
                )
            }
        if (erRevurdering) {
            sikkerLogger.info(
                "Fant tidligere refusjonsutfall for vedtaksperiodeId ${melding.vedtaksperiodeId}. " +
                    "Markerer refusjonsutfall for behandlingId ${melding.behandlingId} som revurdering.",
            )
        }

        val refusjonUtfall =
            melding.tilRefusjonUtfall(UUID.randomUUID().toKotlinUuid(), refusjonskrav, arbeidsgiverNavn, sykmeldtNavn, erRevurdering)

        // Returnerer null hvis utfallet er likt det forrige journalførte utfallet for vedtaksperioden.
        if (erLiktForrigeJournalfoerteUtfall(melding, refusjonUtfall)) {
            return null
        }

        try {
            val lagret = refusjonUtfallRepository.lagre(melding.behandlingId, refusjonUtfall)
            if (lagret) return refusjonUtfall

            // Mot race condition: Bruk alltid det lagrede refusjonsutfallet slik at id-en er den samme i PDF, arkiv og Kafka.
            return checkNotNull(refusjonUtfallRepository.hent(melding.behandlingId)) {
                "Fant ikke lagret refusjonsutfall etter mislykket lagring."
            }
        } catch (e: Exception) {
            throw loggOgKast(
                "Feil ved lagring av refusjonsutfall med behandlingId ${melding.behandlingId} og vedtaksperiodeId ${melding.vedtaksperiodeId}.",
                e,
            )
        }
    }

    private fun erLiktForrigeJournalfoerteUtfall(
        melding: ArbeidstakerVedtakMelding,
        refusjonUtfall: RefusjonUtfall,
    ): Boolean {
        val forrigeUtfall =
            try {
                refusjonUtfallRepository.hentSisteJournalfoerte(melding.vedtaksperiodeId, melding.behandlingId)
            } catch (e: Exception) {
                throw loggOgKast(
                    "Feil ved oppslag av forrige journalførte refusjonsutfall for behandlingId ${melding.behandlingId} og vedtaksperiodeId ${melding.vedtaksperiodeId}.",
                    e,
                )
            }

        return if (forrigeUtfall != null && refusjonUtfall.erLiktUtfall(forrigeUtfall)) {
            (
                "Mottok vedtak med likt refusjonsutfall som forrige journalførte utfall " +
                    "med refusjonsutfallId ${forrigeUtfall.refusjonUtfallId}. " +
                    "Lagrer _ikke_ og sender _ikke_ refusjonsutfall " +
                    "for behandlingId ${melding.behandlingId} og vedtaksperiodeId ${melding.vedtaksperiodeId}."
            ).also {
                logger.info(it)
                sikkerLogger.info(it)
            }
            true
        } else {
            false
        }
    }

    private fun validerArbeidstakerVedtak(melding: ArbeidstakerVedtakMelding) {
        val valideringsfeil = ArbeidstakerVedtakValidator.valider(melding)
        if (valideringsfeil.isEmpty()) {
            return
        } else {
            val exception =
                UgyldigArbeidstakerVedtakException(
                    behandlingId = melding.behandlingId,
                    vedtaksperiodeId = melding.vedtaksperiodeId,
                    feil = valideringsfeil,
                )
            throw loggOgKast(exception.message, exception)
        }
    }

    private fun loggOgKast(
        melding: String,
        feil: Exception,
    ): Exception {
        logger.error(melding)
        sikkerLogger.error(melding, feil)
        return IllegalStateException(melding, feil)
    }

    private fun loggArbeidsgiverOenskerIkkeRefusjon(melding: ArbeidstakerVedtakMelding) {
        val harUtbetalingTilArbeidsgiver = melding.utbetalingsdager.any { it.beloepTilArbeidsgiver > 0 }
        val ider = "behandlingId ${melding.behandlingId} og vedtaksperiodeId ${melding.vedtaksperiodeId}"

        if (harUtbetalingTilArbeidsgiver) {
            "Arbeidsgiver har ikke ønsket refusjon, men arbeidstakervedtaket med $ider har likevel utbetaling til arbeidsgiver. " +
                "Sender _ikke_ refusjonsutfall til arbeidsgiver.".also {
                    logger.warn(it)
                    sikkerLogger.warn("$it Orgnr: ${melding.organisasjonsnummer}")
                }
        } else {
            "Arbeidsgiver har ikke ønsket refusjon. Sender _ikke_ refusjonsutfall til arbeidsgiver for arbeidstakervedtaket med $ider."
                .also {
                    logger.info(it)
                    sikkerLogger.info("$it Orgnr: ${melding.organisasjonsnummer}")
                }
        }
    }
}
