package name.abuchen.portfolio.model;

import static org.hamcrest.CoreMatchers.is;
import static org.hamcrest.MatcherAssert.assertThat;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import org.junit.Test;

import name.abuchen.portfolio.money.CurrencyUnit;
import name.abuchen.portfolio.money.Values;

@SuppressWarnings("nls")
public class WeightDistributionTest
{
    private static final LocalDate BEFORE = LocalDate.of(2020, 1, 1);
    private static final LocalDate CHANGE = LocalDate.of(2020, 6, 1);
    private static final LocalDate AFTER = LocalDate.of(2020, 12, 1);

    private final Security security = new Security("S", CurrencyUnit.EUR);
    private final WeightDistribution<String> distribution = new WeightDistribution<>();

    private void add(String bucket, int percent)
    {
        distribution.add(bucket, new Classification.Assignment(security, percent * Values.Weight.factor()));
    }

    private void add(String bucket, int before, int after)
    {
        var assignment = new Classification.Assignment(security);
        assignment.setHistory(before * Values.Weight.factor(),
                        List.of(new DatedValues.Entry<>(CHANGE, after * Values.Weight.factor())));
        distribution.add(bucket, assignment);
    }

    private Map<String, Long> split(Map<LocalDate, Long> values)
    {
        return distribution.split(security, values, "none");
    }

    @Test
    public void eachAmountIsSplitByTheWeightOfItsDate()
    {
        add("a", 100, 0);
        add("b", 0, 100);

        assertThat(split(Map.of(BEFORE, 100L, CHANGE, 30L, AFTER, 5L)), is(Map.of("a", 100L, "b", 35L)));
    }

    @Test
    public void whatIsNotAssignedOnADateStaysUnassigned()
    {
        add("a", 50, 100);

        assertThat(split(Map.of(BEFORE, 100L, AFTER, 10L)), is(Map.of("a", 60L, "none", 50L)));
    }

    @Test
    public void amountsWithTheSameWeightsAreSummedBeforeRounding()
    {
        add("a", 50);
        add("b", 50);

        // one by one, both halves of 1 would be rounded down and up three times
        assertThat(split(Map.of(BEFORE, 1L, CHANGE, 1L, AFTER, 1L)), is(Map.of("a", 1L, "b", 2L)));
    }

    @Test
    public void nothingIsSplitBeyondTheAmount()
    {
        add("a", 80);
        add("b", 80);

        assertThat(split(Map.of(BEFORE, 100L)), is(Map.of("a", 80L, "b", 20L)));
    }

    @Test
    public void anUnknownVehicleIsUnassigned()
    {
        assertThat(split(Map.of(BEFORE, 100L)), is(Map.of("none", 100L)));
    }
}
