package name.abuchen.portfolio.model;

import static org.hamcrest.CoreMatchers.is;
import static org.hamcrest.MatcherAssert.assertThat;

import java.time.LocalDate;
import java.util.List;

import org.junit.Test;

import name.abuchen.portfolio.model.Classification.Assignment;
import name.abuchen.portfolio.money.CurrencyUnit;

@SuppressWarnings("nls")
public class AssignmentWeightHistoryTest
{
    private static final LocalDate PAST = LocalDate.of(2020, 8, 1);
    private static final LocalDate LATER = LocalDate.of(2022, 1, 1);
    private static final LocalDate FUTURE = LocalDate.now().plusYears(1);

    private final Security security = new Security("S", CurrencyUnit.EUR);

    private Assignment assignment(int initial, Object... changes)
    {
        var assignment = new Assignment(security, initial);
        var entries = new java.util.ArrayList<DatedValues.Entry<Integer>>();
        for (int ii = 0; ii < changes.length; ii += 2)
            entries.add(new DatedValues.Entry<>((LocalDate) changes[ii], (Integer) changes[ii + 1]));
        assignment.setHistory(initial, entries);
        return assignment;
    }

    @Test
    public void withoutHistoryTheWeightIsTheSameOnEveryDate()
    {
        var assignment = new Assignment(security, 6000);

        assertThat(assignment.hasHistory(), is(false));
        assertThat(assignment.getWeight(), is(6000));
        assertThat(assignment.getWeight(LocalDate.MIN), is(6000));
        assertThat(assignment.getWeight(LocalDate.MAX), is(6000));
    }

    @Test
    public void theWeightChangesOnTheValidFromDate()
    {
        var assignment = assignment(6000, PAST, 5300);

        assertThat(assignment.getWeight(PAST.minusDays(1)), is(6000));
        assertThat(assignment.getWeight(PAST), is(5300));
        assertThat(assignment.getWeight(), is(5300));
    }

    @Test
    public void aFutureChangeDoesNotAffectTodaysWeight()
    {
        var assignment = assignment(6000, FUTURE, 5300);

        assertThat(assignment.getWeight(), is(6000));
        assertThat(assignment.getWeight(FUTURE), is(5300));
    }

    @Test
    public void setWeightChangesOnlyThePeriodValidToday()
    {
        var assignment = assignment(6000, PAST, 5300, LATER, 4000, FUTURE, 1000);

        assignment.setWeight(4100);

        assertThat(assignment.getWeight(PAST.minusDays(1)), is(6000));
        assertThat(assignment.getWeight(PAST), is(5300));
        assertThat(assignment.getWeight(), is(4100));
        assertThat(assignment.getWeight(FUTURE), is(1000));
    }

    @Test
    public void setWeightBeforeTheFirstChangeChangesTheInitialWeight()
    {
        var assignment = assignment(6000, FUTURE, 5300);

        assignment.setWeight(6100);

        assertThat(assignment.getInitialWeight(), is(6100));
        assertThat(assignment.getWeight(FUTURE), is(5300));
    }

    @Test
    public void entriesThatDoNotChangeTheWeightAreDropped()
    {
        var assignment = assignment(6000, PAST, 6000, LATER, 5300, FUTURE, 5300);

        assertThat(assignment.getHistory(), is(List.of(new DatedValues.Entry<>(LATER, 5300))));
        assertThat(assignment(6000, PAST, 6000).hasHistory(), is(false));
    }

    @Test
    public void clearHistoryKeepsTodaysWeight()
    {
        var assignment = assignment(6000, PAST, 5300);

        assignment.clearHistory();

        assertThat(assignment.hasHistory(), is(false));
        assertThat(assignment.getWeight(PAST.minusDays(1)), is(5300));
    }

    @Test
    public void copyHasItsOwnHistory()
    {
        var original = assignment(6000, PAST, 5300);
        var copy = original.copyWith(security);

        copy.setWeight(1);

        assertThat(original.getWeight(), is(5300));
        assertThat(copy.getWeight(), is(1));
        assertThat(copy.getWeight(PAST.minusDays(1)), is(6000));
    }

    @Test
    public void addWeightsSumsDateByDate()
    {
        var target = assignment(2000, PAST, 3000);

        target.addWeights(assignment(1000, LATER, 4000), Classification.ONE_HUNDRED_PERCENT);

        assertThat(target.getInitialWeight(), is(3000));
        assertThat(target.getWeight(PAST), is(4000));
        assertThat(target.getWeight(LATER), is(7000));
    }

    @Test
    public void addWeightsCapsEveryDate()
    {
        var target = assignment(8000, PAST, 1000);

        target.addWeights(assignment(5000), Classification.ONE_HUNDRED_PERCENT);

        assertThat(target.getInitialWeight(), is(10000));
        assertThat(target.getWeight(PAST), is(6000));
    }

    @Test
    public void anUnassignedShareOnlyFillsWhatIsFreeOnEachDate()
    {
        // other: 100 % before 2020-08-01, 60 % afterwards: 40 % are free today
        var other = assignment(10000, PAST, 6000);
        var target = assignment(0);

        target.addUnassignedShare(4000, List.of(other, target));

        assertThat(target.getWeight(PAST.minusDays(1)), is(0));
        assertThat(target.getWeight(PAST), is(4000));
        assertThat(target.getWeight(), is(4000));
    }

    @Test
    public void anUnassignedShareWithoutHistoryIsSimplyAdded()
    {
        var other = assignment(6000);
        var target = assignment(1000);

        target.addUnassignedShare(3000, List.of(other, target));

        assertThat(target.getWeight(), is(4000));
        assertThat(target.hasHistory(), is(false));
    }

    @Test
    public void flattenKeepsTheHistory()
    {
        var root = new Classification("root", "Root");
        var child = new Classification(root, "child", "Child");
        root.addChild(child);
        root.addAssignment(assignment(2000, PAST, 3000));
        child.addAssignment(assignment(1000));

        var flat = root.flattenAssignments().getAssignments();

        assertThat(flat.size(), is(1));
        assertThat(flat.get(0).getWeight(PAST.minusDays(1)), is(3000));
        assertThat(flat.get(0).getWeight(PAST), is(4000));
    }

    @Test
    public void flattenKeepsBothAssignmentsWhenOneIsAtOneHundredPercentOnlyToday()
    {
        var root = new Classification("root", "Root");
        var child = new Classification(root, "child", "Child");
        root.addChild(child);
        root.addAssignment(assignment(10000, PAST, 0));
        child.addAssignment(assignment(0, PAST, 10000));

        var flat = root.flattenAssignments().getAssignments();

        assertThat(flat.size(), is(1));
        assertThat(flat.get(0).getWeight(PAST.minusDays(1)), is(10000));
        assertThat(flat.get(0).getWeight(PAST), is(10000));
        assertThat(flat.get(0).hasHistory(), is(false));
    }
}
