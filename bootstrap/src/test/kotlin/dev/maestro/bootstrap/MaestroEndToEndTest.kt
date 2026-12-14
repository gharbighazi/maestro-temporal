package dev.maestro.bootstrap

import dev.partnersim.Behaviour
import dev.partnersim.BehaviourKind
import dev.partnersim.OperationKey
import dev.partnersim.PartnerSimulator
import org.assertj.core.api.Assertions.assertThat
import org.awaitility.kotlin.atMost
import org.awaitility.kotlin.await
import org.awaitility.kotlin.untilAsserted
import org.awaitility.kotlin.withPollInterval
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.http.MediaType
import org.springframework.web.client.RestClient
import org.springframework.web.client.body
import java.time.Duration

/**
 * The scenarios of docs/chapitres/11-prototype.adoc through the real HTTP API, the real database
 * and the embedded partner simulators. Deadlines are shortened (3 days → 2 seconds).
 */
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = [
        "spring.datasource.url=jdbc:h2:mem:e2e;DB_CLOSE_DELAY=-1",
        "maestro.max-callback-timeout=PT2S",
    ],
)
class MaestroEndToEndTest {
    @LocalServerPort
    private var port: Int = 0

    @Autowired
    private lateinit var simulator: PartnerSimulator

    private val client by lazy { RestClient.create("http://localhost:$port") }

    private val study = OperationKey("student", "etude-financiere")
    private val reservation = OperationKey("uber", "reservation-materiel")

    @BeforeEach
    fun resetSimulators() {
        PartnerSimulator.DEFAULT_BEHAVIOURS.forEach(simulator::configure)
        simulator.pendingRequests().forEach { simulator.forget(it.id) }
    }

    private fun startOrder(orderId: String): String {
        val response =
            client.post().uri("/api/workflows/commande-standard/instances")
                .contentType(MediaType.APPLICATION_JSON)
                .body(
                    mapOf(
                        "orderId" to orderId,
                        "attributes" to
                            mapOf(
                                "prix" to "1200.00",
                                "date" to "2026-11-28",
                                "adresseLivraison" to "12 rue des Lilas",
                                "quantiteMateriel" to "4",
                            ),
                    ),
                )
                .retrieve().body<Map<String, String>>()
        return checkNotNull(response?.get("instanceId"))
    }

    @Suppress("UNCHECKED_CAST")
    private fun instance(id: String): Map<String, Any?> = checkNotNull(client.get().uri("/api/instances/$id").retrieve().body<Map<String, Any?>>())

    private fun orderStatus(id: String) = (instance(id)["order"] as Map<*, *>)["status"]

    private fun eventually(assertion: () -> Unit) = await withPollInterval Duration.ofMillis(100) atMost Duration.ofSeconds(15) untilAsserted assertion

    private fun pendingStudyFor(instanceId: String) = simulator.pendingRequests().single { it.callbackUrl.path.contains(instanceId) }

    @Test
    fun `nominal case - student validates, uber reserves`() {
        val id = startOrder("cmd-e2e-1")
        eventually { assertThat(orderStatus(id)).isEqualTo("EN_ETUDE") }

        simulator.sendCallback(pendingStudyFor(id).id, "commande_valide_juridique")

        eventually {
            assertThat(instance(id)["status"]).isEqualTo("COMPLETED")
            assertThat(orderStatus(id)).isEqualTo("MATERIEL_RESERVE")
        }
        val uberCall = simulator.receivedRequests().first { it.key == reservation }
        assertThat(uberCall.body).isEqualTo(mapOf("quantite" to "4", "adresseLivraison" to "12 rue des Lilas"))
        assertThat(uberCall.idempotencyKey).isEqualTo("$id:reservation-materiel:call")
    }

    @Test
    fun `tacit validation - no answer from student before the deadline`() {
        val id = startOrder("cmd-e2e-2")

        eventually {
            assertThat(instance(id)["status"]).isEqualTo("COMPLETED")
            assertThat(orderStatus(id)).isEqualTo("MATERIEL_RESERVE")
        }

        // late refusal: ignored (Q-04)
        simulator.sendCallback(pendingStudyFor(id).id, "commande_refusee_juridique")
        eventually {
            @Suppress("UNCHECKED_CAST")
            val journal = instance(id)["journal"] as List<Map<String, Any?>>
            assertThat(journal.map { it["kind"] }).contains("CALLBACK_IGNORED")
        }
        assertThat(orderStatus(id)).isEqualTo("MATERIEL_RESERVE")
    }

    @Test
    fun `legal refusal stops the workflow`() {
        val id = startOrder("cmd-e2e-3")
        eventually { assertThat(simulator.pendingRequests().any { it.callbackUrl.path.contains(id) }).isTrue() }

        simulator.sendCallback(pendingStudyFor(id).id, "commande_refusee_juridique")

        eventually {
            assertThat(instance(id)["status"]).isEqualTo("STOPPED")
            assertThat(orderStatus(id)).isEqualTo("REFUSEE_JURIDIQUEMENT")
        }
        assertThat(simulator.receivedRequests().none { it.key == reservation && it.idempotencyKey?.startsWith(id) == true }).isTrue()
    }

    @Test
    fun `reservation failure compensates the study`() {
        simulator.configure(reservation, Behaviour(BehaviourKind.REJECT, reason = "matériel indisponible"))
        val id = startOrder("cmd-e2e-4")
        eventually { assertThat(simulator.pendingRequests().any { it.callbackUrl.path.contains(id) }).isTrue() }

        simulator.sendCallback(pendingStudyFor(id).id, "commande_valide_juridique")

        eventually {
            assertThat(instance(id)["status"]).isEqualTo("FAILED")
            assertThat(orderStatus(id)).isEqualTo("ANNULEE")
        }
        val cancellation = simulator.receivedRequests().first { it.key == OperationKey("student", "annuler-etude") }
        assertThat(cancellation.idempotencyKey).isEqualTo("$id:etude-financiere:compensation")
        assertThat((cancellation.body["outputs"] as Map<*, *>)["etudeId"]).isNotNull()
    }

    @Test
    fun `the visualisation page and the definitions are served`() {
        val page = client.get().uri("/").retrieve().body<String>()
        assertThat(page).contains("Maestro · suivi des workflows")

        val definitions = client.get().uri("/api/workflows").retrieve().body<List<Map<String, Any?>>>()
        assertThat(definitions!!.map { it["code"] }).contains("commande-standard", "commande-livree", "commande-reservation-etude")
    }

    @Test
    fun `the editor can validate a workflow with the real engine rules`() {
        val shipped = javaClass.getResource("/workflows/commande-standard-v1.yaml")!!.readText()

        val valid =
            client.post().uri("/api/workflows/validate").contentType(MediaType.parseMediaType("application/yaml"))
                .body(shipped.replace("version: 1", "version: 2")).retrieve().body<Map<String, Any?>>()!!
        val invalid =
            client.post().uri("/api/workflows/validate").contentType(MediaType.TEXT_PLAIN)
                .body(shipped.replace("canonical: uber.reservation-materiel", "canonical: uber.inconnu")).retrieve().body<Map<String, Any?>>()!!

        assertThat(valid["valid"]).isEqualTo(true)
        assertThat(valid["warnings"] as List<*>).isEmpty()
        assertThat(invalid["valid"]).isEqualTo(false)
        assertThat((invalid["errors"] as List<*>).single().toString()).contains("unknown canonical node 'uber.inconnu'")
    }

    @Test
    fun `a version published with the editor is used by new orders, running orders keep theirs`() {
        val shipped = javaClass.getResource("/workflows/commande-standard-v1.yaml")!!.readText()
        val v1 = shipped.replace("code: commande-standard", "code: commande-e2e")
        val v2 = v1.replace("version: 1", "version: 2").replace("order-status: MATERIEL_RESERVE", "order-status: RESERVE_V2")
        fun saveAndPublish(source: String, version: Int) {
            client.post().uri("/api/workflows/drafts").contentType(MediaType.APPLICATION_JSON)
                .body(mapOf("source" to source, "comment" to "v$version")).retrieve().toBodilessEntity()
            client.post().uri("/api/workflows/commande-e2e/versions/$version/publish").retrieve().toBodilessEntity()
        }
        fun startE2eOrder(orderId: String): String =
            checkNotNull(
                client.post().uri("/api/workflows/commande-e2e/instances").contentType(MediaType.APPLICATION_JSON)
                    .body(mapOf("orderId" to orderId, "attributes" to mapOf("prix" to "1", "date" to "2026-11-29", "adresseLivraison" to "x", "quantiteMateriel" to "1")))
                    .retrieve().body<Map<String, String>>()?.get("instanceId"),
            )

        saveAndPublish(v1, 1)
        val first = startE2eOrder("cmd-e2e-v1")
        saveAndPublish(v2, 2)
        val second = startE2eOrder("cmd-e2e-v2")

        listOf(first, second).forEach { id ->
            eventually { assertThat(simulator.pendingRequests().any { it.callbackUrl.path.contains(id) }).isTrue() }
            simulator.sendCallback(pendingStudyFor(id).id, "commande_valide_juridique")
        }
        eventually {
            assertThat(orderStatus(first)).isEqualTo("MATERIEL_RESERVE")
            assertThat(orderStatus(second)).isEqualTo("RESERVE_V2")
        }
        assertThat((instance(first)["workflow"] as Map<*, *>)["version"]).isEqualTo(1)
        assertThat((instance(second)["workflow"] as Map<*, *>)["version"]).isEqualTo(2)

        val histories = client.get().uri("/api/workflow-histories").retrieve().body<List<Map<String, Any?>>>()!!
        val e2e = histories.single { it["code"] == "commande-e2e" }
        assertThat(e2e["current"]).isEqualTo(2)
        assertThat((e2e["versions"] as List<*>).map { (it as Map<*, *>)["instances"] }).containsExactly(1, 1)

        val conflict = client.post().uri("/api/workflows/drafts").contentType(MediaType.APPLICATION_JSON)
            .body(mapOf("source" to v2)).exchange { _, response -> response.statusCode.value() }
        assertThat(conflict).isEqualTo(409)
    }

    @Test
    fun `reservation then study on Temporal - a legal refusal cancels the reservation`() {
        val id =
            checkNotNull(
                client.post().uri("/api/workflows/commande-reservation-etude/instances").contentType(MediaType.APPLICATION_JSON)
                    .body(
                        mapOf(
                            "orderId" to "cmd-e2e-reservation",
                            "attributes" to mapOf("prix" to "1200.00", "date" to "2026-12-14", "adresseLivraison" to "12 rue des Lilas", "quantiteMateriel" to "4"),
                        ),
                    )
                    .retrieve().body<Map<String, String>>()?.get("instanceId"),
            )
        eventually { assertThat(orderStatus(id)).isEqualTo("EN_ETUDE") }

        simulator.sendCallback(pendingStudyFor(id).id, "commande_refusee_juridique")

        eventually {
            assertThat(instance(id)["status"]).isEqualTo("FAILED")
            assertThat(orderStatus(id)).isEqualTo("REFUSEE_JURIDIQUEMENT")
        }
        val cancellation = simulator.receivedRequests().first { it.key == OperationKey("uber", "annuler-reservation") && it.idempotencyKey?.startsWith(id) == true }
        assertThat((cancellation.body["outputs"] as Map<*, *>)["reservationId"]).isNotNull()
    }
}
