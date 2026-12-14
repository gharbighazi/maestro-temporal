package dev.maestro.domain.fixtures

import dev.maestro.domain.definition.CallMode
import dev.maestro.domain.definition.CanonicalNode
import dev.maestro.domain.definition.CanonicalNodeCode
import dev.maestro.domain.definition.Condition
import dev.maestro.domain.definition.Decision
import dev.maestro.domain.definition.NodeDefinition
import dev.maestro.domain.definition.NodeId
import dev.maestro.domain.definition.OutcomeRule
import dev.maestro.domain.definition.OutcomeTrigger
import dev.maestro.domain.definition.ParameterName
import dev.maestro.domain.definition.PartnerCode
import dev.maestro.domain.definition.PartnerOperation
import dev.maestro.domain.definition.PartnerStatus
import dev.maestro.domain.definition.RetryPolicy
import dev.maestro.domain.definition.ValueSource
import dev.maestro.domain.definition.WorkflowDefinition
import dev.maestro.domain.definition.WorkflowDefinitionId
import dev.maestro.domain.order.AttributeName
import dev.maestro.domain.order.Order
import dev.maestro.domain.order.OrderId
import dev.maestro.domain.order.OrderStatus
import java.time.Duration
import java.time.Instant

/** Test data matching the examples of the specification (docs/chapitres/05-workflows-actions.adoc). */
object Fixtures {
    val T0: Instant = Instant.parse("2026-11-28T10:00:00Z")
    val THREE_DAYS: Duration = Duration.ofDays(3)

    val STUDY = NodeId("etude-financiere")
    val RESERVATION = NodeId("reservation-materiel")
    val INSURANCE = NodeId("assurance")
    val DELIVERY = NodeId("livraison")

    val VALID = PartnerStatus("commande_valide_juridique")
    val REFUSED = PartnerStatus("commande_refusee_juridique")
    val RESERVED = PartnerStatus("materiel_reserve")
    val INSURED = PartnerStatus("assure")
    val DELIVERED = PartnerStatus("livre")

    val IN_STUDY = OrderStatus("EN_ETUDE")
    val LEGALLY_VALIDATED = OrderStatus("VALIDEE_JURIDIQUEMENT")
    val LEGALLY_REFUSED = OrderStatus("REFUSEE_JURIDIQUEMENT")
    val EQUIPMENT_RESERVED = OrderStatus("MATERIEL_RESERVE")
    val CANCELLED = OrderStatus("ANNULEE")
    val IN_ANOMALY = OrderStatus("EN_ANOMALIE")

    val RETRY_3_TIMES = RetryPolicy(maxAttempts = 3, initialBackoff = Duration.ofSeconds(10))

    fun params(vararg names: String) = names.map(::ParameterName).toSet()

    fun operation(
        partner: String,
        name: String,
    ) = PartnerOperation(PartnerCode(partner), name)

    val student =
        CanonicalNode(
            code = CanonicalNodeCode("student.etude-financiere"),
            operation = operation("student", "etude-financiere"),
            mode = CallMode.ASYNCHRONOUS,
            parameters = params("prix", "dateCommande", "adresseLivraison"),
            callbackTimeout = THREE_DAYS,
            retryPolicy = RETRY_3_TIMES,
            compensation = operation("student", "annuler-etude"),
        )

    val uber =
        CanonicalNode(
            code = CanonicalNodeCode("uber.reservation-materiel"),
            operation = operation("uber", "reservation-materiel"),
            mode = CallMode.SYNCHRONOUS,
            parameters = params("quantite", "adresseLivraison"),
            retryPolicy = RETRY_3_TIMES,
            compensation = operation("uber", "annuler-reservation"),
        )

    val insurer =
        CanonicalNode(
            code = CanonicalNodeCode("assureur.assurance"),
            operation = operation("assureur", "assurance"),
            mode = CallMode.SYNCHRONOUS,
            parameters = params("prix"),
            compensation = operation("assureur", "resilier"),
        )

    val carrier =
        CanonicalNode(
            code = CanonicalNodeCode("transporteur.livraison"),
            operation = operation("transporteur", "livraison"),
            mode = CallMode.ASYNCHRONOUS,
            parameters = params("reservation", "adresseLivraison"),
            callbackTimeout = Duration.ofDays(5),
        )

    fun source(expression: String) = ValueSource.parse(expression)

    fun studyNode() =
        NodeDefinition(
            id = STUDY,
            canonical = student,
            inputs =
                mapOf(
                    ParameterName("prix") to source("order.prix"),
                    ParameterName("dateCommande") to source("order.date"),
                    ParameterName("adresseLivraison") to source("order.adresseLivraison"),
                ),
            orderStatusOnStart = IN_STUDY,
            outcomes =
                listOf(
                    OutcomeRule(OutcomeTrigger.StatusReceived(VALID), Decision.CONTINUE, LEGALLY_VALIDATED),
                    OutcomeRule(OutcomeTrigger.StatusReceived(REFUSED), Decision.STOP, LEGALLY_REFUSED),
                    OutcomeRule(OutcomeTrigger.TimedOut, Decision.CONTINUE, LEGALLY_VALIDATED),
                ),
        )

    fun reservationNode(after: Set<NodeId> = setOf(STUDY)) =
        NodeDefinition(
            id = RESERVATION,
            canonical = uber,
            after = after,
            condition = Condition(ValueSource.OrderStatusValue, LEGALLY_VALIDATED.value),
            inputs =
                mapOf(
                    ParameterName("quantite") to source("order.quantiteMateriel"),
                    ParameterName("adresseLivraison") to source("order.adresseLivraison"),
                ),
            outcomes = listOf(OutcomeRule(OutcomeTrigger.StatusReceived(RESERVED), Decision.CONTINUE, EQUIPMENT_RESERVED)),
        )

    /** Example 1: student → uber. */
    fun studentThenUber() =
        WorkflowDefinition(
            id = WorkflowDefinitionId("commande-standard", 1),
            nodes = listOf(studyNode(), reservationNode()),
            orderStatusOnFailure = CANCELLED,
            orderStatusOnAnomaly = IN_ANOMALY,
        )

    /** Example 2: student → (uber ∥ assureur) → transporteur. */
    fun withParallelBranches() =
        WorkflowDefinition(
            id = WorkflowDefinitionId("commande-livree", 1),
            nodes =
                listOf(
                    studyNode(),
                    reservationNode(),
                    NodeDefinition(
                        id = INSURANCE,
                        canonical = insurer,
                        after = setOf(STUDY),
                        inputs = mapOf(ParameterName("prix") to source("order.prix")),
                        outcomes = listOf(OutcomeRule(OutcomeTrigger.StatusReceived(INSURED), Decision.CONTINUE)),
                    ),
                    NodeDefinition(
                        id = DELIVERY,
                        canonical = carrier,
                        after = setOf(RESERVATION, INSURANCE),
                        inputs =
                            mapOf(
                                ParameterName("reservation") to source("nodes.reservation-materiel.reservationId"),
                                ParameterName("adresseLivraison") to source("order.adresseLivraison"),
                            ),
                        outcomes = listOf(OutcomeRule(OutcomeTrigger.StatusReceived(DELIVERED), Decision.CONTINUE, OrderStatus("LIVREE"))),
                    ),
                ),
            orderStatusOnFailure = CANCELLED,
            orderStatusOnAnomaly = IN_ANOMALY,
        )

    /** Example of the Temporal exploration: equipment reservation first, then the financial study. */
    fun reservationThenStudy() =
        WorkflowDefinition(
            id = WorkflowDefinitionId("commande-reservation-etude", 1),
            nodes =
                listOf(
                    reservationNode(after = emptySet()).copy(
                        condition = null,
                        outcomes = listOf(OutcomeRule(OutcomeTrigger.StatusReceived(RESERVED), Decision.CONTINUE, EQUIPMENT_RESERVED)),
                    ),
                    studyNode().copy(
                        after = setOf(RESERVATION),
                        outcomes =
                            listOf(
                                OutcomeRule(OutcomeTrigger.StatusReceived(VALID), Decision.CONTINUE, LEGALLY_VALIDATED),
                                OutcomeRule(OutcomeTrigger.StatusReceived(REFUSED), Decision.FAIL, LEGALLY_REFUSED),
                                OutcomeRule(OutcomeTrigger.TimedOut, Decision.CONTINUE, LEGALLY_VALIDATED),
                            ),
                    ),
                ),
            orderStatusOnFailure = CANCELLED,
            orderStatusOnAnomaly = IN_ANOMALY,
        )

    fun anOrder(
        id: String = "cmd-1",
        attributes: Map<String, String> =
            mapOf(
                "prix" to "1200.00",
                "date" to "2026-11-28",
                "adresseLivraison" to "12 rue des Lilas",
                "quantiteMateriel" to "4",
            ),
    ) = Order.create(OrderId(id), attributes.mapKeys { (key, _) -> AttributeName(key) })
}
