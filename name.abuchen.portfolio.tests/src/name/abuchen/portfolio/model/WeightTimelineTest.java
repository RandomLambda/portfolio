package name.abuchen.portfolio.model;

import static org.hamcrest.CoreMatchers.is;
import static org.hamcrest.MatcherAssert.assertThat;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Optional;

import org.junit.Before;
import org.junit.Test;

import name.abuchen.portfolio.money.CurrencyUnit;

@SuppressWarnings("nls")
public class WeightTimelineTest
{
    private static final LocalDate D2020 = LocalDate.of(2020, 8, 1);
    private static final LocalDate D2024 = LocalDate.of(2024, 1, 1);

    private final Security security = new Security("ETF", CurrencyUnit.EUR);
    private final Taxonomy taxonomy = new Taxonomy("Regions");
    private Classification europe;
    private Classification america;
    private Classification asia;

    @Before
    public void setUp()
    {
        var root = new Classification("root", "Root");
        taxonomy.setRootNode(root);
        europe = new Classification(root, "europe", "Europe");
        america = new Classification(root, "america", "America");
        asia = new Classification(root, "asia", "Asia");
        root.addChild(europe);
        root.addChild(america);
        root.addChild(asia);

        europe.addAssignment(new Classification.Assignment(security, 6000));
        america.addAssignment(new Classification.Assignment(security, 4000));
    }

    private WeightTimeline<Classification> reweighted()
    {
        var timeline = WeightTimeline.of(taxonomy, security);
        timeline.addColumn(asia);
        timeline.addRow(D2020);
        timeline.setWeight(europe, D2020, 5300);
        timeline.setWeight(asia, D2020, 700);
        return timeline;
    }

    @Test
    public void withoutHistoryThereIsOnlyTheInitialRow()
    {
        var timeline = WeightTimeline.of(taxonomy, security);

        assertThat(timeline.getDates(), is(List.of(WeightTimeline.BEGINNING)));
        assertThat(timeline.getColumns(), is(List.of(europe, america)));
        assertThat(timeline.getTotal(D2020), is(10000));
        assertThat(timeline.hasChanges(), is(false));
    }

    @Test
    public void aNewRowStartsWithTheWeightsValidOnThatDate()
    {
        var timeline = reweighted();

        timeline.addRow(D2024);

        assertThat(timeline.getWeight(europe, D2024), is(5300));
        assertThat(timeline.getWeight(asia, D2024), is(700));
    }

    @Test
    public void aNewColumnIsZeroOnAllDates()
    {
        var timeline = WeightTimeline.of(taxonomy, security);

        timeline.addColumn(asia);

        assertThat(timeline.getWeight(asia, WeightTimeline.BEGINNING), is(0));
        assertThat(timeline.isHeld(asia), is(false));
    }

    @Test
    public void applyWritesHistoryAndCreatesAssignments()
    {
        WeightTimeline.apply(reweighted(), taxonomy, security);

        var inEurope = europe.getAssignments().get(0);
        assertThat(inEurope.getWeight(D2020.minusDays(1)), is(6000));
        assertThat(inEurope.getWeight(D2020), is(5300));

        // unchanged columns stay without history
        assertThat(america.getAssignments().get(0).hasHistory(), is(false));

        var inAsia = asia.getAssignments().get(0);
        assertThat(inAsia.getInitialWeight(), is(0));
        assertThat(inAsia.getWeight(D2020), is(700));
    }

    @Test
    public void applyRemovesAssignmentsThatAreNeverHeld()
    {
        var timeline = WeightTimeline.of(taxonomy, security);
        timeline.setWeight(america, WeightTimeline.BEGINNING, 0);

        WeightTimeline.apply(timeline, taxonomy, security);

        assertThat(america.getAssignments().isEmpty(), is(true));
        assertThat(europe.getAssignments().size(), is(1));
    }

    @Test
    public void removingTheRowDropsTheHistory()
    {
        WeightTimeline.apply(reweighted(), taxonomy, security);

        var timeline = WeightTimeline.of(taxonomy, security);
        timeline.removeRow(D2020);
        WeightTimeline.apply(timeline, taxonomy, security);

        assertThat(europe.getAssignments().get(0).hasHistory(), is(false));
        assertThat(europe.getAssignments().get(0).getWeight(), is(6000));
        assertThat(asia.getAssignments().isEmpty(), is(true));
    }

    @Test(expected = IllegalArgumentException.class)
    public void theInitialRowCannotBeRemoved()
    {
        WeightTimeline.of(taxonomy, security).removeRow(WeightTimeline.BEGINNING);
    }

    @Test
    public void overAllocationReportsTheFirstDate()
    {
        var timeline = reweighted();
        assertThat(timeline.getFirstOverAllocation(), is(Optional.empty()));

        timeline.setWeight(asia, D2020, 800);

        assertThat(timeline.getFirstOverAllocation(), is(Optional.of(D2020)));
    }

    @Test
    public void editingTheInitialRowDoesNotChangeLaterRows()
    {
        var timeline = reweighted();

        timeline.setWeight(america, WeightTimeline.BEGINNING, 3000);

        assertThat(timeline.getWeight(america, D2020), is(4000));
    }

    @Test
    public void duplicateAssignmentsAreSummedAndMerged()
    {
        europe.addAssignment(new Classification.Assignment(security, 100));

        var timeline = WeightTimeline.of(taxonomy, security);
        assertThat(timeline.getWeight(europe, D2020), is(6100));

        WeightTimeline.apply(timeline, taxonomy, security);

        assertThat(europe.getAssignments().size(), is(1));
        assertThat(europe.getAssignments().get(0).getWeight(), is(6100));
    }

    @Test
    public void distributionUsesTheWeightsOfTheDateAndTheUnassignedRest()
    {
        var distribution = new WeightDistribution<String>();
        WeightTimeline.apply(reweighted(), taxonomy, security);
        distribution.add("europe", europe.getAssignments().get(0));
        distribution.add("asia", asia.getAssignments().get(0));

        var shares = new LinkedHashMap<String, Integer>();
        distribution.forEachShare(security, D2020.minusDays(1), "rest", shares::put);
        assertThat(new ArrayList<>(shares.keySet()), is(List.of("europe", "rest")));
        assertThat(shares.get("rest"), is(4000));

        shares.clear();
        distribution.forEachShare(security, D2020, "rest", shares::put);
        assertThat(shares.get("europe"), is(5300));
        assertThat(shares.get("asia"), is(700));
        assertThat(shares.get("rest"), is(4000));
    }

    @Test
    public void anIncludedVehicleWithoutAssignmentIsFullyUnassigned()
    {
        var other = new Security("O", CurrencyUnit.EUR);
        var distribution = new WeightDistribution<String>();
        distribution.include(other);

        var shares = new LinkedHashMap<String, Integer>();
        distribution.forEachShare(other, D2020, "rest", shares::put);

        assertThat(shares.get("rest"), is(10000));
        assertThat(distribution.getVehicles().contains(other), is(true));
    }
}
