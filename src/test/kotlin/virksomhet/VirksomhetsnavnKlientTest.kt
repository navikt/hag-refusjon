package no.nav.helsearbeidsgiver.virksomhet

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import no.nav.helsearbeidsgiver.brreg.BrregClient
import no.nav.helsearbeidsgiver.brreg.OrgErSlettetException
import no.nav.helsearbeidsgiver.utils.wrapper.Orgnr

private const val VIRKSOMHETSNAVN = "Sprellende Sei Fiskeri AS"
private val ORGNR = Orgnr("896929119")

class VirksomhetsnavnKlientTest :
    FunSpec({
        context("BrregVirksomhetsnavnKlient") {
            test("henter virksomhetsnavn for orgnr fra Brreg") {
                val brregClient =
                    mockk<BrregClient> {
                        coEvery { hentOrganisasjonNavnEllerKastExceptionHvisSlettet(ORGNR.verdi) } returns VIRKSOMHETSNAVN
                    }

                BrregVirksomhetsnavnKlient(brregClient).hentVirksomhetsnavn(ORGNR) shouldBe VIRKSOMHETSNAVN

                coVerify(exactly = 1) { brregClient.hentOrganisasjonNavnEllerKastExceptionHvisSlettet(ORGNR.verdi) }
            }

            test("kaster Exception videre når BrregClienten kaster OrgErSlettetException") {
                val brregClient =
                    mockk<BrregClient> {
                        coEvery { hentOrganisasjonNavnEllerKastExceptionHvisSlettet(any()) } throws
                            OrgErSlettetException(
                                ORGNR.verdi,
                            )
                    }
                shouldThrow<OrgErSlettetException> {
                    BrregVirksomhetsnavnKlient(brregClient).hentVirksomhetsnavn(ORGNR)
                }
            }
        }

//        context("FallbackVirksomhetsnavnKlient") {
//            test("gir virksomhetsnavn fra opprinnelig klient når det finnes") {
//                val opprinneligKlient =
//                    mockk<VirksomhetsnavnKlient> {
//                        coEvery { hentVirksomhetsnavn(ORGNR) } returns VIRKSOMHETSNAVN
//                    }
//
//                VirksomhetsnavnKlientMedFallback(opprinneligKlient).hentVirksomhetsnavn(ORGNR) shouldBe VIRKSOMHETSNAVN
//            }
//
//            test("gir fallback-navn når opprinnelig klient ikke har treff") {
//                val opprinneligKlient =
//                    mockk<VirksomhetsnavnKlient> {
//                        coEvery { hentVirksomhetsnavn(ORGNR) } throws IOException("Fikk ikke treff")
//                    }
//
//                VirksomhetsnavnKlientMedFallback(opprinneligKlient).hentVirksomhetsnavn(ORGNR) shouldBe
//                    VirksomhetsnavnKlientMedFallback.UKJENT_VIRKSOMHETSNAVN
//            }
//
//            test("kaster OrgErSlettetException videre fra opprinnelig klient") {
//                val opprinneligKlient =
//                    mockk<VirksomhetsnavnKlient> {
//                        coEvery { hentVirksomhetsnavn(ORGNR) } throws OrgErSlettetException("Slettet!")
//                    }
//                shouldThrow<OrgErSlettetException> {
//                    VirksomhetsnavnKlientMedFallback(opprinneligKlient).hentVirksomhetsnavn(ORGNR)
//                }
//            }
//        }
    })
