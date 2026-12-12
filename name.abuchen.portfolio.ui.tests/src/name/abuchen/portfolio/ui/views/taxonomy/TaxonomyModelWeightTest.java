package name.abuchen.portfolio.ui.views.taxonomy;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Map;

import org.junit.Test;

import name.abuchen.portfolio.junit.AccountBuilder;
import name.abuchen.portfolio.junit.PortfolioBuilder;
import name.abuchen.portfolio.junit.SecurityBuilder;
import name.abuchen.portfolio.junit.TaxonomyBuilder;
import name.abuchen.portfolio.model.Classification;
import name.abuchen.portfolio.model.Classification.Assignment;
import name.abuchen.portfolio.model.Client;
import name.abuchen.portfolio.model.Security;
import name.abuchen.portfolio.model.Taxonomy;
import name.abuchen.portfolio.money.ExchangeRateProviderFactory;
import name.abuchen.portfolio.money.Values;

/**
 * Weights in the tree of the taxonomy views: actual values, the unassigned
 * remainder and what moving assignments does.
 */
@SuppressWarnings("nls")
public class TaxonomyModelWeightTest
{
    private final Client client = new Client();
    private final Taxonomy taxonomy = new TaxonomyBuilder() //
                    .addClassification("one") //
                    .addClassification("two") //
                    .addTo(client);
    private final Security security = new SecurityBuilder() //
                    .addPrice("2015-01-02", Values.Quote.factorize(100)) //
                    .addTo(client);

    private TaxonomyModel model()
    {
        return new TaxonomyModel(new ExchangeRateProviderFactory(client), client, taxonomy);
    }

    private void deliver(long shares, long amount)
    {
        new PortfolioBuilder(new AccountBuilder().addTo(client)) //
                        .inbound_delivery(security, LocalDate.now().minusDays(1).toString(), shares, amount) //
                        .addTo(client);
    }

    private Assignment assign(String classification, int weight)
    {
        var assignment = new Assignment(security, weight);
        assignment.setData("key", classification);
        taxonomy.getClassificationById(classification).addAssignment(assignment);
        return assignment;
    }

    private static TaxonomyNode node(TaxonomyModel model, String classification)
    {
        return model.getClassificationRootNode().getChildren().stream()
                        .filter(n -> n.getClassification().getId().equals(classification)).findFirst().orElseThrow();
    }

    private Map<String, Long> actuals(TaxonomyModel model)
    {
        var answer = new LinkedHashMap<String, Long>();
        model.getClassificationRootNode().getChildren()
                        .forEach(n -> answer.put(n.getClassification().getId(), n.getActual().getAmount()));
        answer.put("unassigned", model.getUnassignedNode().getActual().getAmount());
        return answer;
    }

    @Test
    public void testThatActualValuesFollowTheWeights()
    {
        deliver(Values.Share.factorize(10), Values.Amount.factorize(1000));
        assign("one", 2500);
        assign("two", 6000);

        assertEquals(Map.of("one", Values.Amount.factorize(250), "two", Values.Amount.factorize(600), "unassigned",
                        Values.Amount.factorize(150)), actuals(model()));
    }

    @Test
    public void testThatActualValuesRoundHalfUp()
    {
        // 1 cent * 50 %
        deliver(Values.Share.factor() / 10000, 1);
        assign("one", 5000);

        assertEquals(Long.valueOf(1), actuals(model()).get("one"));
        assertEquals(Long.valueOf(1), actuals(model()).get("unassigned"));
    }

    @Test
    public void testThatWeightErrorsAreReportedPerVehicle()
    {
        deliver(Values.Share.factorize(10), Values.Amount.factorize(1000));
        assign("one", 2500);
        var model = model();

        assertFalse(model.hasWeightError(node(model, "one").getChildren().get(0)));
        assertEquals(Classification.ONE_HUNDRED_PERCENT, model.getWeightByInvestmentVehicle(security));
    }

    @Test
    public void testThatMoreThanOneHundredPercentIsReportedAsError()
    {
        assign("one", 8000);
        assign("two", 8000);
        var model = model();

        assertEquals(16000, model.getWeightByInvestmentVehicle(security));
        assertTrue(model.hasWeightError(node(model, "one").getChildren().get(0)));
    }

    @Test
    public void testThatMovingKeepsTheAssignment()
    {
        var assignment = assign("one", 2500);
        var model = model();

        node(model, "one").getChildren().get(0).moveTo(node(model, "two"));

        var moved = taxonomy.getClassificationById("two").getAssignments();
        assertTrue(taxonomy.getClassificationById("one").getAssignments().isEmpty());
        assertEquals(1, moved.size());
        assertSame(assignment, moved.get(0));
        assertEquals(2500, assignment.getWeight());
        assertEquals("one", assignment.getData("key"));
    }

    @Test
    public void testThatMovingOntoTheSameVehicleAddsUpTheWeights()
    {
        assign("one", 2500);
        var target = assign("two", 3000);
        var model = model();

        node(model, "one").getChildren().get(0).moveTo(node(model, "two"));

        assertTrue(taxonomy.getClassificationById("one").getAssignments().isEmpty());
        assertEquals(1, taxonomy.getClassificationById("two").getAssignments().size());
        assertEquals(5500, target.getWeight());
        // the data of the moved assignment is lost
        assertEquals("two", target.getData("key"));
    }

    @Test
    public void testThatMergedWeightsAreCappedAtOneHundredPercent()
    {
        assign("one", 8000);
        var target = assign("two", 8000);
        var model = model();

        node(model, "one").getChildren().get(0).moveTo(node(model, "two"));

        assertEquals(Classification.ONE_HUNDRED_PERCENT, target.getWeight());
    }

    @Test
    public void testThatChangingAWeightInTheTreeChangesTheAssignment()
    {
        var assignment = assign("one", 2500);
        var model = model();

        node(model, "one").getChildren().get(0).setWeight(4000);

        assertEquals(4000, assignment.getWeight());
        assertEquals("one", assignment.getData("key"));
    }

    @Test
    public void testThatRemovingANodeRemovesTheAssignment()
    {
        assign("one", 2500);
        var model = model();
        var parent = node(model, "one");

        parent.removeChild(parent.getChildren().get(0));

        assertTrue(taxonomy.getClassificationById("one").getAssignments().isEmpty());
        assertFalse(parent.getChildren().stream().anyMatch(TaxonomyNode::isAssignment));
        assertNull(parent.getChildByInvestmentVehicle(security));
    }
}
