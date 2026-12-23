package name.abuchen.portfolio.snapshot.trades;

import static org.hamcrest.CoreMatchers.is;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.number.IsCloseTo.closeTo;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.Test;

import name.abuchen.portfolio.junit.AccountBuilder;
import name.abuchen.portfolio.junit.PortfolioBuilder;
import name.abuchen.portfolio.junit.SecurityBuilder;
import name.abuchen.portfolio.junit.TaxonomyBuilder;
import name.abuchen.portfolio.junit.TestCurrencyConverter;
import name.abuchen.portfolio.model.Account;
import name.abuchen.portfolio.model.Classification;
import name.abuchen.portfolio.model.Classification.Assignment;
import name.abuchen.portfolio.model.Client;
import name.abuchen.portfolio.model.DatedValues;
import name.abuchen.portfolio.model.Security;
import name.abuchen.portfolio.model.SecurityPrice;
import name.abuchen.portfolio.model.Taxonomy;
import name.abuchen.portfolio.money.Values;
import name.abuchen.portfolio.snapshot.RandomClassifiedClient;

/**
 * Distribution of the profit of trades by partial weights.
 */
@SuppressWarnings("nls")
public class TradesGroupedByTaxonomyWeightTest
{
    private final Client client = new Client();
    private final Taxonomy taxonomy = new TaxonomyBuilder() //
                    .addClassification("one") //
                    .addClassification("two") //
                    .addTo(client);
    private final Security security = new SecurityBuilder() //
                    .addPrice("2015-01-02", Values.Quote.factorize(100)) //
                    .addTo(client);
    private final Account account = new AccountBuilder().addTo(client);

    private List<Trade> closedTrade() throws TradeCollectorException
    {
        new PortfolioBuilder(account) //
                        .buy(security, "2015-01-02", Values.Share.factorize(10), Values.Amount.factorize(1000))
                        .sell(security, "2015-03-02", Values.Share.factorize(10), Values.Amount.factorize(1200))
                        .addTo(client);

        return new TradeCollector(client, new TestCurrencyConverter()).collect(security);
    }

    private void assign(String classification, int weight)
    {
        taxonomy.getClassificationById(classification).addAssignment(new Assignment(security, weight));
    }

    private Map<String, Long> profits(List<Trade> trades)
    {
        var answer = new LinkedHashMap<String, Long>();
        new TradesGroupedByTaxonomy(taxonomy, trades, new TestCurrencyConverter()).asList().forEach(
                        c -> answer.put(c.getTaxonomyClassification().getId(), c.getTotalProfitLoss().getAmount()));
        return answer;
    }

    @Test
    public void testThatProfitIsDistributedByWeight() throws TradeCollectorException
    {
        var trades = closedTrade();
        assign("one", 2500);
        assign("two", 6000);

        assertThat(profits(trades), is(Map.of("one", Values.Amount.factorize(50), "two", Values.Amount.factorize(120),
                        Classification.UNASSIGNED_ID, Values.Amount.factorize(30))));
    }

    @Test
    public void testThatMoreThanOneHundredPercentLeavesNothingUnassigned() throws TradeCollectorException
    {
        var trades = closedTrade();
        assign("one", 8000);
        assign("two", 8000);

        assertThat(profits(trades),
                        is(Map.of("one", Values.Amount.factorize(160), "two", Values.Amount.factorize(160))));
    }

    @Test
    public void testThatZeroWeightCategoriesAreOmitted() throws TradeCollectorException
    {
        var trades = closedTrade();
        assign("one", 0);

        assertThat(profits(trades), is(Map.of(Classification.UNASSIGNED_ID, Values.Amount.factorize(200))));
    }

    private void assign(String classification, int before, String date, int after)
    {
        var assignment = new Assignment(security);
        assignment.setHistory(before, List.of(new DatedValues.Entry<>(LocalDate.parse(date), after)));
        taxonomy.getClassificationById(classification).addAssignment(assignment);
    }

    @Test
    public void testThatAClosedTradeUsesTheWeightOfItsClosingDay() throws TradeCollectorException
    {
        var trades = closedTrade();
        assign("one", 10000, "2016-01-01", 0);
        assign("two", 0, "2016-01-01", 10000);

        assertThat(profits(trades), is(Map.of("one", Values.Amount.factorize(200))));
    }

    @Test
    public void testThatAChangeOnTheClosingDayApplies() throws TradeCollectorException
    {
        var trades = closedTrade();
        assign("one", 10000, "2015-03-02", 2500);

        assertThat(profits(trades), is(Map.of("one", Values.Amount.factorize(50), Classification.UNASSIGNED_ID,
                        Values.Amount.factorize(150))));
    }

    @Test
    public void testThatALeftClassificationIsOmitted() throws TradeCollectorException
    {
        var trades = closedTrade();
        assign("one", 10000, "2015-02-01", 0);

        var grouped = new TradesGroupedByTaxonomy(taxonomy, trades, new TestCurrencyConverter()).asList();

        assertThat(grouped.stream().map(c -> c.getTaxonomyClassification().getId()).toList(),
                        is(List.of(Classification.UNASSIGNED_ID)));
        assertThat(grouped.get(0).getTotalProfitLoss().getAmount(), is(Values.Amount.factorize(200)));
    }

    @Test
    public void testThatAnOpenTradeUsesTheWeightOfToday() throws TradeCollectorException
    {
        security.addPrice(new SecurityPrice(LocalDate.parse("2015-02-02"), Values.Quote.factorize(120)));
        new PortfolioBuilder(account) //
                        .buy(security, "2015-01-02", Values.Share.factorize(10), Values.Amount.factorize(1000))
                        .addTo(client);
        var trades = new TradeCollector(client, new TestCurrencyConverter()).collect(security);
        assign("one", 10000, "2016-01-01", 0);
        assign("two", 0, "2016-01-01", 10000);

        assertThat(profits(trades), is(Map.of("two", Values.Amount.factorize(200))));
    }

    @Test
    public void testThatAccountAssignmentsAreIgnored() throws TradeCollectorException
    {
        var trades = closedTrade();
        taxonomy.getClassificationById("one").addAssignment(new Assignment(account, 5000));

        assertThat(profits(trades), is(Map.of(Classification.UNASSIGNED_ID, Values.Amount.factorize(200))));
    }

    @Test
    public void testThatCategoriesAddUpForRandomClients() throws TradeCollectorException
    {
        for (int seed = 1; seed <= 100; seed++)
        {
            var random = new RandomClassifiedClient(seed, true).assignPartially();
            var converter = new TestCurrencyConverter();

            var collector = new TradeCollector(random.client, converter);
            var trades = new ArrayList<Trade>();
            for (var s : random.client.getSecurities())
                trades.addAll(collector.collect(s));

            var grouped = new TradesGroupedByTaxonomy(random.taxonomy, trades, converter);
            var sum = grouped.asList().stream().mapToLong(c -> c.getTotalProfitLoss().getAmount()).sum();

            assertThat("seed " + seed, (double) sum,
                            closeTo(grouped.getTotalProfitLoss().getAmount(), trades.size() * 3.0 + 3));
        }
    }
}
