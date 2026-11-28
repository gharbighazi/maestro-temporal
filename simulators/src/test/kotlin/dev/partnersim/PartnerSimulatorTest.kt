package dev.partnersim

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.net.URI
import java.time.Duration
import java.util.concurrent.Executors

class PartnerSimulatorTest {
    private val sent = mutableListOf<Triple<URI, String, Map<String, String>>>()
    private val simulator =
        PartnerSimulator(callbackSender = { url, status, outputs -> sent += Triple(url, status, outputs) })

    private val study = OperationKey("student", "etude-financiere")

    @Test
    fun `should acknowledge student and wait for a manual callback by default`() {
        val answer = simulator.handle(study, mapOf("prix" to "1"), "key", "http://maestro/cb")

        assertThat(answer).isInstanceOf(SimulatedAnswer.Accept::class.java)
        val request = simulator.pendingRequests().single()
        assertThat((answer as SimulatedAnswer.Accept).outputs).containsEntry("etudeId", request.id)

        simulator.sendCallback(request.id, "commande_refusee_juridique")
        simulator.sendCallback(request.id, "commande_refusee_juridique")

        assertThat(sent).hasSize(2)
        assertThat(sent.first().first).isEqualTo(URI.create("http://maestro/cb"))
        assertThat(simulator.pendingRequests().single().callbacksSent).isEqualTo(2)
    }

    @Test
    fun `should call back automatically when configured to`() {
        val scheduler = Executors.newSingleThreadScheduledExecutor()
        val automatic = PartnerSimulator(callbackSender = { url, status, outputs -> sent += Triple(url, status, outputs) }, scheduler = scheduler)
        automatic.configure(study, Behaviour(BehaviourKind.ACCEPT_THEN_CALLBACK, status = "commande_valide_juridique", callbackDelay = Duration.ZERO))

        automatic.handle(study, emptyMap(), "key", "http://maestro/cb")
        scheduler.shutdown()
        scheduler.awaitTermination(5, java.util.concurrent.TimeUnit.SECONDS)

        assertThat(sent.single().second).isEqualTo("commande_valide_juridique")
    }

    @Test
    fun `should refuse or fail when configured to`() {
        val reservation = OperationKey("uber", "reservation-materiel")
        simulator.configure(reservation, Behaviour(BehaviourKind.FAIL))
        assertThat(simulator.handle(reservation, emptyMap(), null, null)).isEqualTo(SimulatedAnswer.Fail)

        simulator.configure(reservation, Behaviour(BehaviourKind.REJECT, reason = "plus de stock"))
        assertThat(simulator.handle(reservation, emptyMap(), null, null)).isEqualTo(SimulatedAnswer.Reject("plus de stock"))
        assertThat(simulator.receivedRequests()).hasSize(2)
    }
}
