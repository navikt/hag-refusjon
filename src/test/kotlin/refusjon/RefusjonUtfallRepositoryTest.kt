package no.nav.helsearbeidsgiver.refusjon

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import no.nav.helsearbeidsgiver.db.DatabaseConfig
import no.nav.helsearbeidsgiver.utils.json.fromJson
import no.nav.helsearbeidsgiver.utils.json.parseJson
import org.jetbrains.exposed.v1.jdbc.deleteAll
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.testcontainers.containers.PostgreSQLContainer
import java.util.UUID
import kotlin.uuid.toKotlinUuid

class RefusjonUtfallRepositoryTest :
    FunSpec({
        val postgres = PostgreSQLContainer<Nothing>("postgres:18-alpine")
        var databaseConfig: DatabaseConfig? = null
        lateinit var repository: RefusjonUtfallRepository
        val melding = gyldigMelding(FNR, ORGNR).parseJson().fromJson(ArbeidstakerVedtakMelding.serializer())
        val utfall = melding.tilRefusjonUtfall(UUID.randomUUID().toKotlinUuid(), emptyList(), ARBEIDSGIVER_NAVN, SYKMELDT_NAVN, false)

        fun db() = checkNotNull(databaseConfig).database

        beforeSpec {
            postgres.start()
            databaseConfig = DatabaseConfig(postgres.jdbcUrl, postgres.username, postgres.password)
            repository = RefusjonUtfallRepository(db())
        }

        beforeTest {
            transaction(db()) { RefusjonUtfallEntitet.deleteAll() }
        }

        afterSpec {
            databaseConfig?.close()
            postgres.stop()
        }

        test("hent returnerer null når utfall ikke finnes") {
            repository.hent(melding.behandlingId) shouldBe null
        }

        test("lagrer og henter hele utfallet") {
            repository.lagre(melding.behandlingId, utfall) shouldBe true

            repository.hent(melding.behandlingId) shouldBe utfall
            transaction(db()) {
                RefusjonUtfallEntitet.selectAll().single()[RefusjonUtfallEntitet.refusjonUtfallId] shouldBe utfall.refusjonUtfallId
            }
        }

        test("beholder første utfall når samme behandling lagres på nytt") {
            repository.lagre(melding.behandlingId, utfall) shouldBe true

            repository.lagre(melding.behandlingId, utfall.copy(refusjonUtfallId = UUID.randomUUID().toKotlinUuid())) shouldBe false

            repository.hent(melding.behandlingId) shouldBe utfall
        }

        test("journalpostId er null før arkivering") {
            repository.lagre(melding.behandlingId, utfall)

            repository.hentJournalpostId(utfall.refusjonUtfallId) shouldBe null
        }

        test("lagrer journalpostId på riktig utfall uten å endre utfallsdata") {
            val annetUtfall = utfall.copy(refusjonUtfallId = UUID.randomUUID().toKotlinUuid())
            repository.lagre(melding.behandlingId, utfall)
            repository.lagre(UUID.randomUUID().toKotlinUuid(), annetUtfall)

            repository.lagreJournalpostId(utfall.refusjonUtfallId, JOURNALPOST_ID)
            repository.lagreJournalpostId(utfall.refusjonUtfallId, JOURNALPOST_ID)

            repository.hentJournalpostId(utfall.refusjonUtfallId) shouldBe JOURNALPOST_ID
            repository.hentJournalpostId(annetUtfall.refusjonUtfallId) shouldBe null
            repository.hent(melding.behandlingId) shouldBe utfall
        }

        test("lagring av journalpostId feiler hvis utfallet ikke finnes") {
            shouldThrow<IllegalStateException> {
                repository.lagreJournalpostId(utfall.refusjonUtfallId, JOURNALPOST_ID)
            }
        }

        test("finnesForAnnenBehandling er false når ingen utfall finnes for vedtaksperioden") {
            repository.finnesForAnnenBehandling(melding.vedtaksperiodeId, melding.behandlingId) shouldBe false
        }

        test("finnesForAnnenBehandling ser bort fra utfall for samme behandling") {
            repository.lagre(melding.behandlingId, utfall)

            repository.finnesForAnnenBehandling(melding.vedtaksperiodeId, melding.behandlingId) shouldBe false
        }

        test("finnesForAnnenBehandling er true når en annen behandling har utfall for samme vedtaksperiode") {
            repository.lagre(melding.behandlingId, utfall)

            repository.finnesForAnnenBehandling(melding.vedtaksperiodeId, UUID.randomUUID().toKotlinUuid()) shouldBe true
        }

        test("finnesForAnnenBehandling ser bort fra utfall for andre vedtaksperioder") {
            repository.lagre(melding.behandlingId, utfall)

            repository.finnesForAnnenBehandling(UUID.randomUUID().toKotlinUuid(), UUID.randomUUID().toKotlinUuid()) shouldBe false
        }

        test("erRevurdering lagres og leses tilbake") {
            repository.lagre(melding.behandlingId, utfall.copy(erRevurdering = true))

            repository.hent(melding.behandlingId)?.erRevurdering shouldBe true
        }

        test("hentSisteJournalfoerte returnerer null når ingen utfall finnes for vedtaksperioden") {
            repository.hentSisteJournalfoerte(melding.vedtaksperiodeId, melding.behandlingId) shouldBe null
        }

        test("hentSisteJournalfoerte ser bort fra utfall uten journalpost") {
            repository.lagre(UUID.randomUUID().toKotlinUuid(), utfall)

            repository.hentSisteJournalfoerte(melding.vedtaksperiodeId, melding.behandlingId) shouldBe null
        }

        test("hentSisteJournalfoerte ser bort fra utfall for samme behandling") {
            repository.lagre(melding.behandlingId, utfall)
            repository.lagreJournalpostId(utfall.refusjonUtfallId, JOURNALPOST_ID)

            repository.hentSisteJournalfoerte(melding.vedtaksperiodeId, melding.behandlingId) shouldBe null
        }

        test("hentSisteJournalfoerte ser bort fra utfall for andre vedtaksperioder") {
            repository.lagre(UUID.randomUUID().toKotlinUuid(), utfall)
            repository.lagreJournalpostId(utfall.refusjonUtfallId, JOURNALPOST_ID)

            repository.hentSisteJournalfoerte(UUID.randomUUID().toKotlinUuid(), melding.behandlingId) shouldBe null
        }

        test("hentSisteJournalfoerte returnerer det sist opprettede journalførte utfallet") {
            val eldste = utfall
            val nyesteJournalfoerte = utfall.copy(refusjonUtfallId = UUID.randomUUID().toKotlinUuid())
            val nyesteUtenJournalpost = utfall.copy(refusjonUtfallId = UUID.randomUUID().toKotlinUuid())
            listOf(eldste, nyesteJournalfoerte, nyesteUtenJournalpost).forEach {
                repository.lagre(UUID.randomUUID().toKotlinUuid(), it)
            }
            repository.lagreJournalpostId(eldste.refusjonUtfallId, JOURNALPOST_ID)
            repository.lagreJournalpostId(nyesteJournalfoerte.refusjonUtfallId, JOURNALPOST_ID)

            repository.hentSisteJournalfoerte(melding.vedtaksperiodeId, melding.behandlingId) shouldBe nyesteJournalfoerte
        }
    })
