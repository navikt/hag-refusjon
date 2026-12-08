package no.nav.helsearbeidsgiver.refusjon

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import no.nav.hag.utils.bakgrunnsjobb.Bakgrunnsjobb
import no.nav.hag.utils.bakgrunnsjobb.exception.AvbrytJobbException
import no.nav.helsearbeidsgiver.bakgrunnsjobb.ArbeidstakerVedtakJobb
import no.nav.helsearbeidsgiver.bakgrunnsjobb.JOB_TYPE
import no.nav.helsearbeidsgiver.db.DatabaseConfig
import no.nav.helsearbeidsgiver.kafka.SisTolker
import no.nav.helsearbeidsgiver.utils.json.toJson
import no.nav.helsearbeidsgiver.utils.test.wrapper.genererGyldig
import no.nav.helsearbeidsgiver.utils.wrapper.Fnr
import no.nav.helsearbeidsgiver.utils.wrapper.Orgnr
import org.jetbrains.exposed.v1.jdbc.deleteAll
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.testcontainers.containers.PostgreSQLContainer
import java.util.UUID
import kotlin.uuid.toKotlinUuid

class ArbeidstakerVedtakRepositoryTest :
    FunSpec({
        val postgres = PostgreSQLContainer<Nothing>("postgres:18-alpine")
        var databaseConfig: DatabaseConfig? = null
        lateinit var repository: ArbeidstakerVedtakRepository
        val vedtak = arbeidstakerVedtakMeldingMock(Fnr.genererGyldig(), Orgnr.genererGyldig())
        val tolker = SisTolker()

        fun db() = checkNotNull(databaseConfig).database

        fun rader() =
            transaction(db()) {
                ArbeidstakerVedtakEntitet.selectAll().toList()
            }

        fun nyBehandling() = vedtak.copy(behandlingId = UUID.randomUUID().toKotlinUuid())

        fun ArbeidstakerVedtakMelding.tilBakgrunnsjobb() =
            Bakgrunnsjobb(type = JOB_TYPE, dataJson = toJson(ArbeidstakerVedtakMelding.serializer()))

        beforeSpec {
            postgres.start()
            databaseConfig = DatabaseConfig(postgres.jdbcUrl, postgres.username, postgres.password)
            repository = ArbeidstakerVedtakRepository(db())
        }

        beforeTest {
            transaction(db()) { ArbeidstakerVedtakEntitet.deleteAll() }
        }

        afterSpec {
            databaseConfig?.close()
            postgres.stop()
        }

        test("lagrer vedtak som JSONB med vedtaksperiodeId, fnr og orgnr i egne kolonner") {
            repository.lagre(vedtak) shouldBe true

            val rad = rader().single()
            rad[ArbeidstakerVedtakEntitet.behandlingId] shouldBe vedtak.behandlingId
            rad[ArbeidstakerVedtakEntitet.vedtaksperiodeId] shouldBe vedtak.vedtaksperiodeId
            rad[ArbeidstakerVedtakEntitet.fnr] shouldBe vedtak.foedselsnummer.toString()
            rad[ArbeidstakerVedtakEntitet.orgnr] shouldBe vedtak.organisasjonsnummer.toString()
            rad[ArbeidstakerVedtakEntitet.melding] shouldBe vedtak
            rad[ArbeidstakerVedtakEntitet.opprettet] shouldNotBe null
            transaction(db()) {
                exec("SELECT pg_typeof(melding)::text FROM arbeidstaker_vedtak") { result ->
                    result.next()
                    result.getString(1) shouldBe "jsonb"
                }
            }
        }

        test("beholder innhold og opprettelsestidspunkt når samme behandling lagres på nytt") {
            repository.lagre(vedtak) shouldBe true
            val foersteRad = rader().single()

            repository.lagre(vedtak.copy(sykepengegrunnlag = 1.0)) shouldBe false

            val rad = rader().single()
            rad[ArbeidstakerVedtakEntitet.melding] shouldBe vedtak
            rad[ArbeidstakerVedtakEntitet.opprettet] shouldBe foersteRad[ArbeidstakerVedtakEntitet.opprettet]
        }

        test("lagrer flere behandlinger for samme vedtaksperiode") {
            val andreVedtak = nyBehandling()

            repository.lagre(vedtak) shouldBe true
            repository.lagre(andreVedtak) shouldBe true

            rader().map { it[ArbeidstakerVedtakEntitet.behandlingId] }.toSet() shouldBe
                setOf(vedtak.behandlingId, andreVedtak.behandlingId)
        }

        test("lagrer samme melding bare én gang ved samtidige forsøk") {
            val resultater =
                coroutineScope {
                    List(3) {
                        async(Dispatchers.IO) { repository.lagre(vedtak) }
                    }.awaitAll()
                }

            resultater.count { it } shouldBe 1
            rader() shouldHaveSize 1
        }

        test("utelater ukjente felt og lagrer ukjent dagtype som UKJENT_DAG") {
            val melding =
                vedtak.copy(
                    utbetalingsdager =
                        listOf(
                            utbetalingsdagMock(),
                        ),
                )
            val json =
                melding
                    .toJson(ArbeidstakerVedtakMelding.serializer())
                    .toString()
                    .replace("\"NavDag\"", "\"EnNyDagtype\"")
                    .replaceFirst("{", """{"ekstraFelt":"lagres ikke",""")

            repository.lagre(checkNotNull(tolker.lesMelding(json)))

            rader()
                .single()[ArbeidstakerVedtakEntitet.melding]
                .utbetalingsdager
                .single()
                .type shouldBe Utbetalingsdagtype.UKJENT_DAG
            transaction(db()) {
                exec("SELECT melding::text FROM arbeidstaker_vedtak") { result ->
                    result.next()
                    result.getString(1).contains("ekstraFelt") shouldBe false
                }
            }
        }

        test("nytt vedtak er MOTTATT og venter på eldre vedtak på samme vedtaksperiode") {
            val foersteVedtak = nyBehandling()
            val andreVedtak = nyBehandling()

            repository.lagre(foersteVedtak)
            repository.lagre(andreVedtak)

            repository.hentStatusForEldreUbehandlede(foersteVedtak.behandlingId) shouldBe emptyList()
            repository.hentStatusForEldreUbehandlede(andreVedtak.behandlingId) shouldBe listOf(ArbeidstakerVedtakStatus.MOTTATT)
        }

        test("hentStatusForEldreUbehandlede returnerer bare eldre, ubehandlede vedtak på samme vedtaksperiode") {
            val eldsteBehandlet = nyBehandling()
            val eldreStoppet = nyBehandling()
            val eldreAvbrutt = nyBehandling()
            val eldreMottatt = nyBehandling()
            val annenVedtaksperiode = nyBehandling().copy(vedtaksperiodeId = UUID.randomUUID().toKotlinUuid())
            val gjeldende = nyBehandling()
            val nyere = nyBehandling()

            listOf(eldsteBehandlet, eldreStoppet, eldreAvbrutt, eldreMottatt, annenVedtaksperiode, gjeldende, nyere).forEach {
                repository.lagre(it)
            }
            repository.oppdaterStatus(eldsteBehandlet.behandlingId, ArbeidstakerVedtakStatus.BEHANDLET)
            repository.oppdaterStatus(eldreStoppet.behandlingId, ArbeidstakerVedtakStatus.STOPPET)
            repository.oppdaterStatus(eldreAvbrutt.behandlingId, ArbeidstakerVedtakStatus.AVBRUTT)

            repository.hentStatusForEldreUbehandlede(gjeldende.behandlingId) shouldBe
                listOf(ArbeidstakerVedtakStatus.STOPPET, ArbeidstakerVedtakStatus.MOTTATT)
            repository.hentStatusForEldreUbehandlede(eldsteBehandlet.behandlingId) shouldBe emptyList()
            repository.hentStatusForEldreUbehandlede(annenVedtaksperiode.behandlingId) shouldBe emptyList()
        }

        test("avbrutt vedtak blokkerer ikke neste vedtak på samme vedtaksperiode") {
            val vedtakService = mockk<VedtakService>()
            val jobb = ArbeidstakerVedtakJobb(vedtakService, repository)
            val foersteVedtak = nyBehandling()
            val andreVedtak = nyBehandling()
            repository.lagre(foersteVedtak)
            repository.lagre(andreVedtak)

            coEvery { vedtakService.behandle(match { it.behandlingId == foersteVedtak.behandlingId }) } throws
                AvbrytJobbException("avbrutt")
            coEvery { vedtakService.behandle(match { it.behandlingId == andreVedtak.behandlingId }) } returns Unit

            shouldThrow<AvbrytJobbException> { jobb.prosesser(foersteVedtak.tilBakgrunnsjobb()) }
            jobb.prosesser(andreVedtak.tilBakgrunnsjobb())

            coVerify(exactly = 1) { vedtakService.behandle(match { it.behandlingId == andreVedtak.behandlingId }) }
            rader().associate { it[ArbeidstakerVedtakEntitet.behandlingId] to it[ArbeidstakerVedtakEntitet.status] } shouldBe
                mapOf(
                    foersteVedtak.behandlingId to ArbeidstakerVedtakStatus.AVBRUTT,
                    andreVedtak.behandlingId to ArbeidstakerVedtakStatus.BEHANDLET,
                )
        }

        test("hentStatusForEldreUbehandlede feiler når vedtaket ikke finnes") {
            shouldThrow<IllegalStateException> {
                repository.hentStatusForEldreUbehandlede(UUID.randomUUID().toKotlinUuid())
            }
        }

        test("oppdaterStatus feiler når vedtaket ikke finnes") {
            shouldThrow<IllegalStateException> {
                repository.oppdaterStatus(UUID.randomUUID().toKotlinUuid(), ArbeidstakerVedtakStatus.BEHANDLET)
            }
        }
    })
