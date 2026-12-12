package name.abuchen.portfolio.snapshot.filter;

import static org.hamcrest.CoreMatchers.is;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.number.IsCloseTo.closeTo;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import org.junit.Before;
import org.junit.Test;

import name.abuchen.portfolio.junit.AccountBuilder;
import name.abuchen.portfolio.junit.PortfolioBuilder;
import name.abuchen.portfolio.junit.SecurityBuilder;
import name.abuchen.portfolio.junit.TaxonomyBuilder;
import name.abuchen.portfolio.junit.TestCurrencyConverter;
import name.abuchen.portfolio.model.AccountTransaction;
import name.abuchen.portfolio.model.Classification;
import name.abuchen.portfolio.model.Classification.Assignment;
import name.abuchen.portfolio.model.Client;
import name.abuchen.portfolio.model.PortfolioTransaction;
import name.abuchen.portfolio.model.Security;
import name.abuchen.portfolio.model.Taxonomy;
import name.abuchen.portfolio.model.Transaction.Unit;
import name.abuchen.portfolio.money.CurrencyUnit;
import name.abuchen.portfolio.money.Money;
import name.abuchen.portfolio.money.Values;
import name.abuchen.portfolio.snapshot.PerformanceIndex;
import name.abuchen.portfolio.snapshot.PortfolioSnapshot;
import name.abuchen.portfolio.util.Interval;

/**
 * How a partial taxonomy assignment weight is applied: one weight for every
 * transaction and every date.
 */
@SuppressWarnings("nls")
public class ClassificationWeightCharacterizationTest
{
    private static final int SIXTY_PERCENT = 60 * Classification.ONE_HUNDRED_PERCENT / 100;

    private Client client;
    private Taxonomy taxonomy;
    private Security security;

    @Before
    public void setup()
    {
        client = new Client();

        taxonomy = new TaxonomyBuilder() //
                        .addClassification("equity") //
                        .addClassification("equity", "europe") //
                        .addClassification("equity", "america") //
                        .addTo(client);

        security = new SecurityBuilder() //
                        .addPrice("2010-01-01", Values.Quote.factorize(100)) //
                        .addPrice("2015-01-01", Values.Quote.factorize(110)) //
                        .addTo(client);
    }

    @Test
    public void testThatBuyAndSellOfAnUnassignedAccountBecomeWeightedDeliveries()
    {
        assign("equity", security, SIXTY_PERCENT);

        var account = new AccountBuilder().addTo(client);

        new PortfolioBuilder(account) //
                        .buy(security, "2010-01-01", Values.Share.factorize(10), Values.Amount.factorize(1000),
                                        Values.Amount.factorize(10), Values.Amount.factorize(5))
                        .sell(security, "2011-01-01", Values.Share.factorize(5), Values.Amount.factorize(500),
                                        Values.Amount.factorize(10), Values.Amount.factorize(5))
                        .addTo(client);

        var transactions = filter("equity").getPortfolios().get(0).getTransactions();
        assertThat(transactions.size(), is(2));

        // inbound: 60% of the amount minus 60% of the taxes
        assertDelivery(transactions, PortfolioTransaction.Type.DELIVERY_INBOUND, Values.Share.factorize(6),
                        Values.Amount.factorize(597), Values.Amount.factorize(6));

        // outbound: 60% of the amount plus 60% of the taxes
        assertDelivery(transactions, PortfolioTransaction.Type.DELIVERY_OUTBOUND, Values.Share.factorize(3),
                        Values.Amount.factorize(303), Values.Amount.factorize(6));
    }

    @Test
    public void testThatDividendIsWeightedAndRemovedFromAnUnassignedAccount()
    {
        assign("equity", security, SIXTY_PERCENT);

        new AccountBuilder() //
                        .dividend("2010-06-01", Values.Amount.factorize(100), Values.Amount.factorize(20), security)
                        .addTo(client);

        var transactions = filter("equity").getAccounts().get(0).getTransactions();
        assertThat(transactions.size(), is(2));

        assertAccountTransaction(transactions, AccountTransaction.Type.DIVIDENDS, Values.Amount.factorize(72));
        assertAccountTransaction(transactions, AccountTransaction.Type.REMOVAL, Values.Amount.factorize(72));
    }

    @Test
    public void testThatBuyIsSplitIfAccountAndSecurityHaveDifferentWeights()
    {
        assign("equity", security, SIXTY_PERCENT);

        var account = new AccountBuilder() //
                        .assign(taxonomy, "equity", Classification.ONE_HUNDRED_PERCENT / 2) //
                        .addTo(client);

        new PortfolioBuilder(account) //
                        .buy(security, "2010-01-01", Values.Share.factorize(10), Values.Amount.factorize(1000),
                                        Values.Amount.factorize(10), Values.Amount.factorize(5))
                        .addTo(client);

        var result = filter("equity");

        var transactions = result.getPortfolios().get(0).getTransactions();
        assertThat(transactions.size(), is(2));

        var buy = only(transactions, PortfolioTransaction.Type.BUY);
        assertThat(buy.getAmount(), is(Values.Amount.factorize(500)));
        assertThat(buy.getShares(), is(502512563L));

        var delivery = only(transactions, PortfolioTransaction.Type.DELIVERY_INBOUND);
        assertThat(delivery.getAmount(), is(Values.Amount.factorize(97)));
        assertThat(delivery.getShares(), is(97487437L));
    }

    @Test
    public void testThatAnAccountAssignedWithZeroWeightLeavesAnEmptyPurchase()
    {
        assign("equity", security, SIXTY_PERCENT);

        var account = new AccountBuilder().assign(taxonomy, "equity", 0).addTo(client);

        new PortfolioBuilder(account) //
                        .buy(security, "2010-01-01", Values.Share.factorize(10), Values.Amount.factorize(1000))
                        .addTo(client);

        var transactions = filter("equity").getPortfolios().get(0).getTransactions();
        assertThat(transactions.size(), is(2));

        var buy = only(transactions, PortfolioTransaction.Type.BUY);
        assertThat(buy.getAmount(), is(0L));
        assertThat(buy.getShares(), is(0L));

        assertThat(only(transactions, PortfolioTransaction.Type.DELIVERY_INBOUND).getShares(),
                        is(Values.Share.factorize(6)));
    }

    @Test
    public void testThatWeightsOfSubClassificationsAreAddedUp()
    {
        assign("europe", security, 30 * Classification.ONE_HUNDRED_PERCENT / 100);
        assign("america", security, 20 * Classification.ONE_HUNDRED_PERCENT / 100);

        new PortfolioBuilder() //
                        .inbound_delivery(security, "2010-01-01", Values.Share.factorize(10),
                                        Values.Amount.factorize(1000))
                        .addTo(client);

        assertThat(filter("equity").getPortfolios().get(0).getTransactions().get(0).getShares(),
                        is(Values.Share.factorize(5)));
        assertThat(filter("europe").getPortfolios().get(0).getTransactions().get(0).getShares(),
                        is(Values.Share.factorize(3)));
    }

    @Test
    public void testThatPerformanceOfAClassificationUsesTheWeightedValue()
    {
        assign("equity", security, SIXTY_PERCENT);

        new PortfolioBuilder() //
                        .inbound_delivery(security, "2010-01-01", Values.Share.factorize(10),
                                        Values.Amount.factorize(1000))
                        .addTo(client);

        var warnings = new ArrayList<Exception>();
        var index = PerformanceIndex.forClassification(client, new TestCurrencyConverter(),
                        taxonomy.getClassificationById("equity"),
                        Interval.of(LocalDate.parse("2010-01-01"), LocalDate.parse("2015-01-31")), warnings);

        assertThat(warnings.isEmpty(), is(true));
        assertThat(index.getTotals()[index.getTotals().length - 1], is(Values.Amount.factorize(660)));
        assertThat(index.getFinalAccumulatedPercentage(), is(closeTo(0.1, 0.000001)));
    }

    @Test
    public void testThatTheSameWeightAppliesToEveryDate()
    {
        assign("equity", security, SIXTY_PERCENT);

        var portfolio = new PortfolioBuilder() //
                        .inbound_delivery(security, "2010-01-01", Values.Share.factorize(10),
                                        Values.Amount.factorize(1000))
                        .addTo(client);

        assertThat(valueAt(portfolio, "2010-01-01"), is(Money.of(CurrencyUnit.EUR, Values.Amount.factorize(600))));
        assertThat(valueAt(portfolio, "2015-01-01"), is(Money.of(CurrencyUnit.EUR, Values.Amount.factorize(660))));
    }

    private Money valueAt(name.abuchen.portfolio.model.Portfolio portfolio, String date)
    {
        return PortfolioSnapshot.create(portfolio, new TestCurrencyConverter(), LocalDate.parse(date)) //
                        .groupByTaxonomy(taxonomy) //
                        .getCategories() //
                        .filter(c -> c.getClassification().equals(taxonomy.getClassificationById("equity"))) //
                        .findFirst().orElseThrow().getValuation();
    }

    private void assign(String classificationId, Security vehicle, int weight)
    {
        taxonomy.getClassificationById(classificationId).addAssignment(new Assignment(vehicle, weight));
    }

    private Client filter(String classificationId)
    {
        return new ClientClassificationFilter(taxonomy.getClassificationById(classificationId)).filter(client);
    }

    private PortfolioTransaction only(List<PortfolioTransaction> transactions, PortfolioTransaction.Type type)
    {
        var matches = transactions.stream().filter(t -> t.getType() == type).toList();
        assertThat(matches.size(), is(1));
        return matches.get(0);
    }

    private void assertDelivery(List<PortfolioTransaction> transactions, PortfolioTransaction.Type type, long shares,
                    long amount, long fees)
    {
        var t = only(transactions, type);
        assertThat(t.getShares(), is(shares));
        assertThat(t.getAmount(), is(amount));
        assertThat(t.getUnitSum(Unit.Type.FEE).getAmount(), is(fees));
        assertThat(t.getUnitSum(Unit.Type.TAX).getAmount(), is(0L));
    }

    private void assertAccountTransaction(List<AccountTransaction> transactions, AccountTransaction.Type type,
                    long amount)
    {
        var matches = transactions.stream().filter(t -> t.getType() == type).toList();
        assertThat(matches.size(), is(1));
        assertThat(matches.get(0).getAmount(), is(amount));
    }
}
