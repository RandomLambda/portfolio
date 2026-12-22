package name.abuchen.portfolio.ui.wizards.security;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.junit.Before;
import org.junit.Test;

import name.abuchen.portfolio.junit.TaxonomyBuilder;
import name.abuchen.portfolio.model.Classification;
import name.abuchen.portfolio.model.Classification.Assignment;
import name.abuchen.portfolio.model.Client;
import name.abuchen.portfolio.model.DatedValues;
import name.abuchen.portfolio.model.Security;
import name.abuchen.portfolio.model.Taxonomy;
import name.abuchen.portfolio.model.WeightTimeline;
import name.abuchen.portfolio.money.CurrencyUnit;
import name.abuchen.portfolio.ui.wizards.security.EditSecurityModel.ClassificationLink;
import name.abuchen.portfolio.ui.wizards.security.EditSecurityModel.TaxonomyDesignation;

/**
 * The security dialog with weights that change over time.
 */
@SuppressWarnings("nls")
public class TaxonomyDesignationWeightHistoryTest
{
    private static final LocalDate CHANGE = LocalDate.now().minusYears(1);

    private Security security;
    private Taxonomy taxonomy;

    @Before
    public void setUp()
    {
        var client = new Client();
        security = new Security("S", CurrencyUnit.EUR);
        client.addSecurity(security);

        taxonomy = new TaxonomyBuilder() //
                        .addClassification("one") //
                        .addClassification("two") //
                        .addTo(client);
    }

    private Classification classification(String id)
    {
        return taxonomy.getClassificationById(id);
    }

    private Assignment assign(String id, int initial, int changed)
    {
        var assignment = new Assignment(security);
        assignment.setHistory(initial, List.of(new DatedValues.Entry<>(CHANGE, changed)));
        classification(id).addAssignment(assignment);
        return assignment;
    }

    private TaxonomyDesignation designation()
    {
        return new TaxonomyDesignation(taxonomy, security);
    }

    private static Map<String, Integer> links(TaxonomyDesignation designation)
    {
        return designation.getLinks().stream()
                        .collect(Collectors.toMap(l -> l.getClassification().getId(), ClassificationLink::getWeight));
    }

    @Test
    public void testThatTheLinksShowTheWeightsOfToday()
    {
        assign("one", 10000, 6000);
        assign("two", 0, 4000);

        var designation = designation();

        assertTrue(designation.hasWeightHistory());
        assertEquals(Map.of("one", 6000, "two", 4000), links(designation));
    }

    @Test
    public void testThatSavingWithoutChangesKeepsTheHistory()
    {
        var assignment = assign("one", 10000, 6000);
        var history = assignment.getHistory();

        designation().applyChanges();

        assertSame(assignment, classification("one").getAssignments().get(0));
        assertEquals(history, assignment.getHistory());
        assertEquals(10000, assignment.getInitialWeight());
    }

    @Test
    public void testThatAWeightOfZeroTodayDoesNotBlockSaving()
    {
        assign("one", 10000, 0);

        var designation = designation();

        assertEquals(Map.of("one", 0), links(designation));
        assertTrue(designation.validateAssignments().isOK());
    }

    @Test
    public void testThatEditsOfTheHistoryAreSaved()
    {
        var assignment = new Assignment(security, 10000);
        classification("one").addAssignment(assignment);
        var designation = designation();

        var timeline = designation.getTimeline();
        timeline.addColumn(classification("two"));
        timeline.addRow(CHANGE);
        timeline.setWeight(classification("one"), CHANGE, 7000);
        timeline.setWeight(classification("two"), CHANGE, 3000);
        designation.setTimeline(timeline);

        assertFalse(assignment.hasHistory());
        designation.applyChanges();

        assertEquals(10000, assignment.getWeight(CHANGE.minusDays(1)));
        assertEquals(7000, assignment.getWeight(CHANGE));
        assertEquals(3000, classification("two").getAssignments().get(0).getWeight(CHANGE));
        assertEquals(0, classification("two").getAssignments().get(0).getInitialWeight());
    }

    @Test
    public void testThatRemovingAllDatesReturnsToPlainWeights()
    {
        var assignment = assign("one", 10000, 6000);
        assign("two", 0, 4000);
        var designation = designation();

        var timeline = designation.getTimeline();
        timeline.removeRow(CHANGE);
        designation.setTimeline(timeline);

        assertFalse(designation.hasWeightHistory());
        assertEquals(Map.of("one", 10000), links(designation));

        designation.applyChanges();

        assertFalse(assignment.hasHistory());
        assertEquals(10000, assignment.getWeight());
        assertTrue(classification("two").getAssignments().isEmpty());
    }

    @Test
    public void testThatUnsavedWeightsAreTheStartOfTheHistory()
    {
        var assignment = new Assignment(security, 10000);
        classification("one").addAssignment(assignment);
        var designation = designation();

        designation.getLinks().get(0).setWeight(3000);

        assertEquals(3000, designation.getTimeline().getWeight(classification("one"), WeightTimeline.BEGINNING));
        assertEquals(10000, assignment.getWeight());
    }

    @Test
    public void testThatTooMuchOnAnEarlierDateIsReported()
    {
        assign("one", 10000, 6000);
        assign("two", 2000, 4000);

        assertFalse(designation().validateAssignments().isOK());
    }
}
