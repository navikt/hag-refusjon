package no.nav.helsearbeidsgiver.refusjon

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import no.nav.helsearbeidsgiver.utils.json.fromJson
import no.nav.helsearbeidsgiver.utils.json.parseJson
import no.nav.helsearbeidsgiver.utils.test.wrapper.genererGyldig
import no.nav.helsearbeidsgiver.utils.wrapper.Fnr
import no.nav.helsearbeidsgiver.utils.wrapper.Orgnr
import java.time.LocalDateTime
import kotlin.uuid.Uuid

class RefusjonUtfallSammenligningTest :
    FunSpec({
        val melding = gyldigMelding(FNR, ORGNR).parseJson().fromJson(ArbeidstakerVedtakMelding.serializer())
        val utfall =
            melding
                .tilRefusjonUtfall(Uuid.random(), emptyList(), ARBEIDSGIVER_NAVN, SYKMELDT_NAVN, false)
                .copy(
                    inntektsmeldingIder = listOf(Uuid.random(), Uuid.random()),
                    refusjonskrav =
                        Refusjonskrav(
                            beloepPerMaaned = 30000.0,
                            endringer = listOf(RefusjonskravEndring(melding.fom.plusDays(5), 20000.0)),
                        ),
                )

        test("utfall er likt seg selv") {
            utfall.erLiktUtfall(utfall.copy()) shouldBe true
        }

        test("rekkefølgen på inntektsmeldingIder har ikke betydning") {
            utfall.erLiktUtfall(utfall.copy(inntektsmeldingIder = utfall.inntektsmeldingIder.reversed())) shouldBe true
        }

        test("felter som ikke inngår i sammenligningen har ikke betydning") {
            val annet =
                utfall.copy(
                    refusjonUtfallId = Uuid.random(),
                    sykepengegrunnlag = utfall.sykepengegrunnlag + 1,
                    arbeidstakervedtakFattetTidspunkt = LocalDateTime.now(),
                    sykmeldtNavn = "Kari Nordmann",
                    arbeidsgiverNavn = "Annen bedrift AS",
                    arbeidstakerVedtakMelding = utfall.arbeidstakerVedtakMelding.copy(behandlingId = Uuid.random()),
                    erRevurdering = true,
                )

            utfall.erLiktUtfall(annet) shouldBe true
        }

        val daggruppe = utfall.daggrupper.first()
        val refusjonskrav = checkNotNull(utfall.refusjonskrav)

        listOf(
            "vedtaksperiodeId" to utfall.copy(vedtaksperiodeId = Uuid.random()),
            "sykmeldingId" to utfall.copy(sykmeldingId = Uuid.random()),
            "inntektsmeldingIder" to utfall.copy(inntektsmeldingIder = utfall.inntektsmeldingIder + Uuid.random()),
            "fnr" to utfall.copy(fnr = generateSequence { Fnr.genererGyldig() }.first { it != utfall.fnr }),
            "orgnr" to utfall.copy(orgnr = generateSequence { Orgnr.genererGyldig() }.first { it != utfall.orgnr }),
            "fom" to utfall.copy(fom = utfall.fom.minusDays(1)),
            "tom" to utfall.copy(tom = utfall.tom.plusDays(1)),
            "daggrupper.antallDager" to utfall.medFoersteDaggruppe(daggruppe.copy(antallDager = daggruppe.antallDager + 1)),
            "daggrupper.sykepengeStatus" to
                utfall.medFoersteDaggruppe(
                    daggruppe.copy(sykepengeStatus = SykepengeStatus.entries.first { it != daggruppe.sykepengeStatus }),
                ),
            "daggrupper.sykdomsgrad" to utfall.medFoersteDaggruppe(daggruppe.copy(sykdomsgrad = daggruppe.sykdomsgrad - 1)),
            "daggrupper.beloepUtbetaltTilArbeidsgiverPerDag" to
                utfall.medFoersteDaggruppe(
                    daggruppe.copy(beloepUtbetaltTilArbeidsgiverPerDag = daggruppe.beloepUtbetaltTilArbeidsgiverPerDag + 1),
                ),
            "daggrupper.beloepUtbetaltTilArbeidsgiver" to
                utfall.medFoersteDaggruppe(daggruppe.copy(beloepUtbetaltTilArbeidsgiver = daggruppe.beloepUtbetaltTilArbeidsgiver + 1)),
            "daggrupper (antall)" to utfall.copy(daggrupper = utfall.daggrupper + daggruppe),
            "refusjonskrav (null)" to utfall.copy(refusjonskrav = null),
            "refusjonskrav.beloepPerMaaned" to utfall.copy(refusjonskrav = refusjonskrav.copy(beloepPerMaaned = 1.0)),
            "refusjonskrav.endringer" to utfall.copy(refusjonskrav = refusjonskrav.copy(endringer = emptyList())),
            "refusjonskrav.endringer.startdato" to
                utfall.copy(
                    refusjonskrav =
                        refusjonskrav.copy(endringer = refusjonskrav.endringer.map { it.copy(startdato = it.startdato.plusDays(1)) }),
                ),
            "refusjonskrav.endringer.beloep" to
                utfall.copy(
                    refusjonskrav = refusjonskrav.copy(endringer = refusjonskrav.endringer.map { it.copy(beloep = it.beloep + 1) }),
                ),
            "beloepUtbetaltTilArbeidsgiver" to utfall.copy(beloepUtbetaltTilArbeidsgiver = utfall.beloepUtbetaltTilArbeidsgiver + 1),
        ).forEach { (felt, annet) ->
            test("utfall er ulikt når $felt er endret") {
                utfall.erLiktUtfall(annet) shouldBe false
            }
        }
    })

private fun RefusjonUtfall.medFoersteDaggruppe(daggruppe: Daggruppe): RefusjonUtfall =
    copy(daggrupper = listOf(daggruppe) + daggrupper.drop(1))
