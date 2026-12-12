package name.abuchen.portfolio.snapshot;

import static org.hamcrest.CoreMatchers.is;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.number.IsCloseTo.closeTo;
import static org.junit.Assert.assertArrayEquals;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.Parameterized;
import org.junit.runners.Parameterized.Parameter;
import org.junit.runners.Parameterized.Parameters;

import name.abuchen.portfolio.junit.TestCurrencyConverter;
import name.abuchen.portfolio.model.Classification;
import name.abuchen.portfolio.model.Classification.Assignment;
import name.abuchen.portfolio.model.ClientTestUtilities;
import name.abuchen.portfolio.model.Portfolio;
import name.abuchen.portfolio.model.PortfolioTransaction;
import name.abuchen.portfolio.snapshot.filter.ClientClassificationFilter;
import name.abuchen.portfolio.util.Interval;

/**
 * Properties that hold for any client and any weights.
 */
@RunWith(Parameterized.class)
@SuppressWarnings("nls")
public class ClassificationInvariantsTest
{
    /** every transaction can be off by one cent because of rounding */
    private static final double CENTS = RandomClassifiedClient.TRANSACTIONS * 2;

    @Parameters(name = "seed {0}")
    public static List<Integer> seeds()
    {
        return IntStream.rangeClosed(1, 60).boxed().toList();
    }

    @Parameter
    public int seed;

    private static List<LocalDate> dates()
    {
        var dates = new ArrayList<LocalDate>();
        for (var date = RandomClassifiedClient.START; !date.isAfter(RandomClassifiedClient.END); date = date
                        .plusMonths(3))
            dates.add(date);
        return dates;
    }

    @Test
    public void testThatFilteredClassificationsAddUpToTheWholeClient()
    {
        var random = new RandomClassifiedClient(seed, true).assignCompletely();

        var parts = random.classifications.stream().map(c -> new ClientClassificationFilter(c).filter(random.client))
                        .toList();

        for (var date : dates())
        {
            var whole = ClientSnapshot.create(random.client, new TestCurrencyConverter(), date).getMonetaryAssets()
                            .getAmount();
            var sum = parts.stream().mapToLong(p -> ClientSnapshot.create(p, new TestCurrencyConverter(), date)
                            .getMonetaryAssets().getAmount()).sum();

            assertThat("value at " + date, (double) sum, closeTo(whole, CENTS));
        }
    }

    @Test
    public void testThatTheTaxonomyRootEqualsTheSumOfItsClassifications()
    {
        var random = new RandomClassifiedClient(seed, true).assignCompletely();

        var root = new ClientClassificationFilter(random.taxonomy.getRoot()).filter(random.client);

        for (var date : dates())
        {
            var whole = ClientSnapshot.create(random.client, new TestCurrencyConverter(), date).getMonetaryAssets()
                            .getAmount();
            var filtered = ClientSnapshot.create(root, new TestCurrencyConverter(), date).getMonetaryAssets()
                            .getAmount();

            assertThat("value at " + date, (double) filtered, closeTo(whole, CENTS));
        }
    }

    @Test
    public void testThatFilteringDoesNotChangeTheSource()
    {
        var random = new RandomClassifiedClient(seed, true).assignPartially();
        var before = ClientTestUtilities.toString(random.client);

        random.classifications.forEach(c -> new ClientClassificationFilter(c).filter(random.client));

        assertThat(ClientTestUtilities.toString(random.client), is(before));
    }

    @Test
    public void testThatHoldingsAreScaledWithTheWeightOfTheSecurity()
    {
        var random = new RandomClassifiedClient(seed, true).assignPartially();

        for (var classification : random.classifications)
        {
            var filtered = new ClientClassificationFilter(classification).filter(random.client);

            for (var assignment : classification.getAssignments())
            {
                for (int ii = 0; ii < 2; ii++)
                {
                    var source = random.client.getPortfolios().get(ii);
                    var target = filtered.getPortfolios().get(ii);
                    var vehicle = assignment.getInvestmentVehicle();

                    var expected = netShares(source, vehicle) * (double) assignment.getWeight()
                                    / Classification.ONE_HUNDRED_PERCENT;

                    assertThat(classification.getName() + " " + vehicle.getName(), (double) netShares(target, vehicle),
                                    closeTo(expected, RandomClassifiedClient.TRANSACTIONS));
                }
            }
        }
    }

    @Test
    public void testThatFullAssignmentKeepsValuationAndPerformance()
    {
        // without taxes: the filtered view is a pre-tax view
        var random = new RandomClassifiedClient(seed, false);
        var classification = random.classifications.get(0);
        random.vehicles().forEach(v -> classification.addAssignment(new Assignment(v)));

        var interval = Interval.of(RandomClassifiedClient.START.minusDays(1), RandomClassifiedClient.END);
        var converter = new TestCurrencyConverter();
        var warnings = new ArrayList<Exception>();

        var expected = PerformanceIndex.forClient(random.client, converter, interval, warnings);
        var actual = PerformanceIndex.forClassification(random.client, converter, classification, interval, warnings);

        assertArrayEquals(expected.getTotals(), actual.getTotals());
        assertArrayEquals(expected.getAccumulatedPercentage(), actual.getAccumulatedPercentage(), 0.000001);
    }

    private static long netShares(Portfolio portfolio, Object security)
    {
        return portfolio.getTransactions().stream() //
                        .filter(t -> t.getSecurity() == security) //
                        .mapToLong(ClassificationInvariantsTest::signedShares).sum();
    }

    private static long signedShares(PortfolioTransaction t)
    {
        return t.getType().isPurchase() ? t.getShares() : -t.getShares();
    }
}
