package name.abuchen.portfolio.ui.views.taxonomy;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.time.LocalDate;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.Test;

import name.abuchen.portfolio.junit.AccountBuilder;
import name.abuchen.portfolio.junit.PortfolioBuilder;
import name.abuchen.portfolio.junit.SecurityBuilder;
import name.abuchen.portfolio.junit.TaxonomyBuilder;
import name.abuchen.portfolio.model.Classification.Assignment;
import name.abuchen.portfolio.model.Client;
import name.abuchen.portfolio.model.DatedValues;
import name.abuchen.portfolio.model.Security;
import name.abuchen.portfolio.model.Taxonomy;
import name.abuchen.portfolio.model.WeightTimeline;
import name.abuchen.portfolio.money.ExchangeRateProviderFactory;
import name.abuchen.portfolio.money.Values;

/**
 * The tree of the taxonomy views with weights that change over time.
 */
@SuppressWarnings("nls")
public class TaxonomyModelWeightHistoryTest
{
    private static final LocalDate CHANGE = LocalDate.now().minusYears(1);

    private final Client client = new Client();
    private final Taxonomy taxonomy = new TaxonomyBuilder() //
                    .addClassification("one") //
                    .addClassification("two") //
                    .addTo(client);
    private final Security security = new SecurityBuilder() //
                    .addPrice("2015-01-02", Values.Quote.factorize(100)) //
                    .addTo(client);

    public TaxonomyModelWeightHistoryTest()
    {
        new PortfolioBuilder(new AccountBuilder().addTo(client)) //
                        .inbound_delivery(security, "2015-01-02", Values.Share.factorize(10),
                                        Values.Amount.factorize(1000)) //
                        .addTo(client);
    }

    private TaxonomyModel model()
    {
        return new TaxonomyModel(new ExchangeRateProviderFactory(client), client, taxonomy);
    }

    private Assignment assign(String classification, int initial, int changed)
    {
        var assignment = new Assignment(security);
        assignment.setHistory(initial, List.of(new DatedValues.Entry<>(CHANGE, changed)));
        taxonomy.getClassificationById(classification).addAssignment(assignment);
        return assignment;
    }

    private List<Assignment> assignments(String classification)
    {
        return taxonomy.getClassificationById(classification).getAssignments();
    }

    private static TaxonomyNode node(TaxonomyModel model, String classification)
    {
        return model.getClassificationRootNode().getChildren().stream()
                        .filter(n -> n.getClassification().getId().equals(classification)).findFirst().orElseThrow();
    }

    private TaxonomyNode unassigned(TaxonomyModel model)
    {
        return model.getUnassignedNode().getChildByInvestmentVehicle(security);
    }

    @Test
    public void testThatTheUnassignedShareFollowsTheWeightsOfToday()
    {
        assign("one", 10000, 6000);
        var model = model();

        assertEquals(4000, unassigned(model).getWeight());
        assertEquals(Values.Amount.factorize(600), node(model, "one").getActual().getAmount());
        assertEquals(Values.Amount.factorize(400), model.getUnassignedNode().getActual().getAmount());
        assertFalse(model.hasWeightError(node(model, "one").getChildren().get(0)));
    }

    @Test
    public void testThatNothingIsUnassignedIfTheWeightsOfTodayAddUp()
    {
        assign("one", 5000, 10000);

        assertNull(unassigned(model()));
    }

    @Test
    public void testThatAnUnassignedShareKeepsNoHistory()
    {
        assign("one", 10000, 6000);
        var model = model();

        node(model, "one").getChildren().get(0).moveTo(model.getUnassignedNode());
        model.recalculate();

        assertTrue(assignments("one").isEmpty());
        assertEquals(10000, unassigned(model).getWeight());
    }

    @Test
    public void testThatMergingAddsTheWeightsOfEveryDate()
    {
        assign("one", 5000, 2000);
        var target = new Assignment(security, 3000);
        taxonomy.getClassificationById("two").addAssignment(target);
        var model = model();

        node(model, "one").getChildren().get(0).moveTo(node(model, "two"));

        assertTrue(assignments("one").isEmpty());
        assertEquals(8000, target.getWeight(CHANGE.minusDays(1)));
        assertEquals(5000, target.getWeight(CHANGE));
    }

    @Test
    public void testThatAssigningTheUnassignedShareNeverExceedsTheFreeShare()
    {
        assign("one", 10000, 6000);
        var model = model();

        unassigned(model).moveTo(node(model, "two"));
        model.recalculate();

        var added = assignments("two").get(0);
        assertEquals(0, added.getWeight(CHANGE.minusDays(1)));
        assertEquals(4000, added.getWeight(CHANGE));
        assertNull(unassigned(model));
    }

    @Test
    public void testThatAssigningTheUnassignedShareToTheSameClassificationFillsItUp()
    {
        var assignment = assign("one", 10000, 6000);
        var model = model();

        unassigned(model).moveTo(node(model, "one"));
        model.recalculate();

        assertFalse(assignment.hasHistory());
        assertEquals(10000, assignment.getWeight());
        assertNull(unassigned(model));
    }

    @Test
    public void testThatTheTreeFollowsChangesOfTheWeightHistory()
    {
        assign("one", 10000, 6000);
        var model = model();
        var dirty = new AtomicInteger();
        model.addDirtyListener(dirty::incrementAndGet);

        var timeline = WeightTimeline.of(taxonomy, security);
        timeline.addColumn(taxonomy.getClassificationById("two"));
        timeline.setWeight(taxonomy.getClassificationById("two"), CHANGE, 4000);
        WeightTimeline.apply(timeline, taxonomy, security);
        model.assignmentsChanged(security);

        assertNotNull(node(model, "two").getChildByInvestmentVehicle(security));
        assertNull(unassigned(model));
        assertEquals(1, dirty.get());

        timeline.setWeight(taxonomy.getClassificationById("two"), CHANGE, 0);
        WeightTimeline.apply(timeline, taxonomy, security);
        model.assignmentsChanged(security);

        assertNull(node(model, "two").getChildByInvestmentVehicle(security));
        assertEquals(4000, unassigned(model).getWeight());
    }

    @Test
    public void testThatAnAssignmentWithoutWeightTodayStaysVisible()
    {
        assign("one", 10000, 0);
        var model = model();

        assertNotNull(node(model, "one").getChildByInvestmentVehicle(security));
        assertTrue(model.hasWeightHistory(security));
        assertEquals(10000, unassigned(model).getWeight());
    }
}
