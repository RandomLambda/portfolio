package name.abuchen.portfolio.snapshot;

import static org.hamcrest.CoreMatchers.is;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.number.IsCloseTo.closeTo;

import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Map;

import org.junit.Test;

import name.abuchen.portfolio.junit.AccountBuilder;
import name.abuchen.portfolio.junit.PortfolioBuilder;
import name.abuchen.portfolio.junit.SecurityBuilder;
import name.abuchen.portfolio.junit.TaxonomyBuilder;
import name.abuchen.portfolio.junit.TestCurrencyConverter;
import name.abuchen.portfolio.model.Classification;
import name.abuchen.portfolio.model.Classification.Assignment;
import name.abuchen.portfolio.model.Client;
import name.abuchen.portfolio.model.Security;
import name.abuchen.portfolio.model.Taxonomy;
import name.abuchen.portfolio.money.CurrencyUnit;
import name.abuchen.portfolio.money.Money;
import name.abuchen.portfolio.money.Values;

/**
 * Partial weights in the taxonomy snapshot behind the statement of assets and
 * the pie, donut and tree map charts.
 */
@SuppressWarnings("nls")
public class ClassificationGroupingWeightTest
{
    private static final LocalDate DATE = LocalDate.parse("2015-06-01");

    private final Client client = new Client();
    private final Taxonomy taxonomy = new TaxonomyBuilder() //
                    .addClassification("equity") //
                    .addClassification("equity", "europe") //
                    .addClassification("europe", "swiss") //
                    .addClassification("debt") //
                    .addTo(client);

    private Security security(String currency, long price)
    {
        return new SecurityBuilder(currency).addPrice("2015-01-02", Values.Quote.factorize(price)).addTo(client);
    }

    private void deliver(Security security, long shares, long amount)
    {
        new PortfolioBuilder(new AccountBuilder().addTo(client)) //
                        .inbound_delivery(security, "2015-01-02", shares, amount) //
                        .addTo(client);
    }

    private void assign(String classification, Object vehicle, int weight)
    {
        var assignment = vehicle instanceof Security s ? new Assignment(s, weight)
                        : new Assignment((name.abuchen.portfolio.model.Account) vehicle, weight);
        taxonomy.getClassificationById(classification).addAssignment(assignment);
    }

    private Map<String, Long> group()
    {
        var answer = new LinkedHashMap<String, Long>();
        ClientSnapshot.create(client, new TestCurrencyConverter(), DATE).groupByTaxonomy(taxonomy).getCategories()
                        .forEach(c -> answer.put(c.getClassification().getId(), c.getValuation().getAmount()));
        return answer;
    }

    @Test
    public void testThatSubClassificationsRollUpAndTheRestIsUnassigned()
    {
        var security = security(CurrencyUnit.EUR, 100);
        deliver(security, Values.Share.factorize(10), Values.Amount.factorize(1000));

        assign("equity", security, 1000);
        assign("europe", security, 2000);
        assign("swiss", security, 3000);
        assign("debt", security, 500);

        assertThat(group(), is(Map.of("equity", Values.Amount.factorize(600), "debt", Values.Amount.factorize(50),
                        Classification.UNASSIGNED_ID, Values.Amount.factorize(350))));
    }

    @Test
    public void testThatAccountsAreSplitLikeSecurities()
    {
        var account = new AccountBuilder().deposit_("2015-01-02", Values.Amount.factorize(1000)).addTo(client);
        assign("debt", account, 2500);

        assertThat(group(), is(Map.of("debt", Values.Amount.factorize(250), Classification.UNASSIGNED_ID,
                        Values.Amount.factorize(750))));
    }

    @Test
    public void testThatMoreThanOneHundredPercentIsCountedTwice()
    {
        var security = security(CurrencyUnit.EUR, 100);
        deliver(security, Values.Share.factorize(10), Values.Amount.factorize(1000));

        assign("equity", security, 8000);
        assign("debt", security, 8000);

        assertThat(group(), is(Map.of("equity", Values.Amount.factorize(800), "debt", Values.Amount.factorize(800))));
    }

    @Test
    public void testThatZeroWeightCreatesAnEmptyCategory()
    {
        var security = security(CurrencyUnit.EUR, 100);
        deliver(security, Values.Share.factorize(10), Values.Amount.factorize(1000));

        assign("debt", security, 0);

        assertThat(group(), is(Map.of("debt", 0L, Classification.UNASSIGNED_ID, Values.Amount.factorize(1000))));
    }

    @Test
    public void testThatForeignCurrencyIsConvertedBeforeSummingUp()
    {
        var security = security(CurrencyUnit.USD, 100);
        deliver(security, Values.Share.factorize(10), Values.Amount.factorize(1000));

        assign("debt", security, 5000);

        var snapshot = ClientSnapshot.create(client, new TestCurrencyConverter(), DATE);
        var categories = group();

        assertThat((double) categories.get("debt") + categories.get(Classification.UNASSIGNED_ID),
                        closeTo(snapshot.getMonetaryAssets().getAmount(), 1));
        assertThat((double) categories.get("debt"), closeTo(categories.get(Classification.UNASSIGNED_ID), 1));
    }

    @Test
    public void testThatSplitPositionsRoundSharesHalfDown()
    {
        var security = security(CurrencyUnit.EUR, 100);
        deliver(security, 3, 101);

        var position = ClientSnapshot.create(client, new TestCurrencyConverter(), DATE).getPositionsByVehicle()
                        .get(security).getPosition();

        assertThat(SecurityPosition.split(position, 5000).getShares(), is(1L));
    }

    @Test
    public void testThatCategoriesAddUpForRandomClients()
    {
        for (int seed = 1; seed <= 100; seed++)
        {
            var random = new RandomClassifiedClient(seed, true).assignPartially();
            var date = RandomClassifiedClient.START.plusDays(seed * 7L);

            var snapshot = ClientSnapshot.create(random.client, new TestCurrencyConverter(), date);
            var sum = snapshot.groupByTaxonomy(random.taxonomy).getCategories()
                            .mapToLong(c -> c.getValuation().getAmount()).sum();

            assertThat("seed " + seed, (double) sum, closeTo(snapshot.getMonetaryAssets().getAmount(), 10));
        }
    }

    @Test
    public void testThatFilterRoundsHalfEven()
    {
        var security = security(CurrencyUnit.EUR, 100);
        deliver(security, Values.Share.factorize(1), 101);
        deliver(security, Values.Share.factorize(1), 103);
        assign("debt", security, 5000);

        var filtered = new name.abuchen.portfolio.snapshot.filter.ClientClassificationFilter(
                        taxonomy.getClassificationById("debt")).filter(client);

        var amounts = filtered.getPortfolios().stream().flatMap(p -> p.getTransactions().stream())
                        .map(t -> t.getAmount()).sorted().toList();

        assertThat(amounts, is(java.util.List.of(50L, 52L)));
    }

    @Test
    public void testThatEmptyAccountsAreIgnored()
    {
        var account = new AccountBuilder().addTo(client);
        assign("debt", account, 5000);

        assertThat(group(), is(Map.of()));
        assertThat(ClientSnapshot.create(client, new TestCurrencyConverter(), DATE).getMonetaryAssets(),
                        is(Money.of(CurrencyUnit.EUR, 0)));
    }
}
