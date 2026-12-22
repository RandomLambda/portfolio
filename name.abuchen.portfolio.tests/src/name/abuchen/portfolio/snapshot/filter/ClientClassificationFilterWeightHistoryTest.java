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
import name.abuchen.portfolio.junit.TestCurrencyConverter;
import name.abuchen.portfolio.model.Account;
import name.abuchen.portfolio.model.AccountTransaction;
import name.abuchen.portfolio.model.Classification;
import name.abuchen.portfolio.model.Client;
import name.abuchen.portfolio.model.DatedValues;
import name.abuchen.portfolio.model.InvestmentVehicle;
import name.abuchen.portfolio.model.Portfolio;
import name.abuchen.portfolio.model.PortfolioTransaction;
import name.abuchen.portfolio.model.Security;
import name.abuchen.portfolio.money.Values;
import name.abuchen.portfolio.snapshot.PerformanceIndex;
import name.abuchen.portfolio.util.Interval;

/**
 * Weights that change over time: the price goes from 100 to 121 while the
 * weight changes on 2020-01-02.
 */
@SuppressWarnings("nls")
public class ClientClassificationFilterWeightHistoryTest
{
    private static final LocalDate START = LocalDate.of(2019, 12, 31);
    private static final LocalDate CHANGE = LocalDate.of(2020, 1, 2);
    private static final LocalDate END = LocalDate.of(2020, 1, 3);

    private Client client;
    private Security security;
    private Account account;
    private Portfolio portfolio;
    private Classification classification;

    @Before
    public void setUp()
    {
        client = new Client();

        security = new SecurityBuilder() //
                        .addPrice("2019-12-01", Values.Quote.factorize(100)) //
                        .addPrice("2020-01-01", Values.Quote.factorize(100)) //
                        .addPrice("2020-01-02", Values.Quote.factorize(110)) //
                        .addPrice("2020-01-03", Values.Quote.factorize(121)) //
                        .addTo(client);

        account = new AccountBuilder() //
                        .deposit_("2019-12-01", Values.Amount.factorize(2000)) //
                        .addTo(client);

        portfolio = new PortfolioBuilder(account) //
                        .buy(security, "2019-12-01", Values.Share.factorize(10), Values.Amount.factorize(1000))
                        .addTo(client);

        var root = new Classification("root", "Root");
        classification = new Classification(root, "c", "C");
        root.addChild(classification);
    }

    private void assign(InvestmentVehicle vehicle, int percent)
    {
        classification.addAssignment(new Classification.Assignment(vehicle, percent * Values.Weight.factor()));
    }

    private void assign(InvestmentVehicle vehicle, int before, int after)
    {
        assign(vehicle, before, CHANGE, after);
    }

    private void assign(InvestmentVehicle vehicle, int before, LocalDate date, int after)
    {
        var assignment = new Classification.Assignment(vehicle);
        assignment.setHistory(before * Values.Weight.factor(),
                        List.of(new DatedValues.Entry<>(date, after * Values.Weight.factor())));
        classification.addAssignment(assignment);
    }

    private Client filter()
    {
        return new ClientClassificationFilter(classification).filter(client);
    }

    private double totalReturn(Client filtered)
    {
        var warnings = new ArrayList<Exception>();
        var index = PerformanceIndex.forClient(filtered, new TestCurrencyConverter(), Interval.of(START, END),
                        warnings);
        assertThat(warnings.isEmpty(), is(true));
        return index.getFinalAccumulatedPercentage();
    }

    private double shares(Client filtered, LocalDate date)
    {
        return filtered.getPortfolios().get(0).getTransactions().stream() //
                        .filter(t -> !t.getDateTime().toLocalDate().isAfter(date)) //
                        .mapToLong(t -> t.getType().isPurchase() ? t.getShares() : -t.getShares()) //
                        .sum() / Values.Share.divider();
    }

    private double balance(Client filtered, LocalDate date)
    {
        return filtered.getAccounts().get(0).getCurrentAmount(date.plusDays(1).atStartOfDay())
                        / Values.Amount.divider();
    }

    @Test
    public void aHigherWeightIsNeitherGainNorLoss()
    {
        assign(security, 50, 100);

        var filtered = filter();

        assertThat(shares(filtered, CHANGE.minusDays(1)), is(5d));
        assertThat(shares(filtered, CHANGE), is(10d));
        assertThat(totalReturn(filtered), closeTo(0.21, 1e-10));
    }

    @Test
    public void aLowerWeightIsNeitherGainNorLoss()
    {
        assign(security, 100, 25);

        var filtered = filter();

        // outflows are booked at the end of the day before
        assertThat(shares(filtered, CHANGE.minusDays(2)), is(10d));
        assertThat(shares(filtered, CHANGE.minusDays(1)), is(2.5d));
        assertThat(shares(filtered, END), is(2.5d));
        assertThat(totalReturn(filtered), closeTo(0.21, 1e-10));
    }

    @Test
    public void anInstrumentCanEnterTheClassification()
    {
        assign(security, 0, 100);

        var filtered = filter();

        assertThat(shares(filtered, CHANGE.minusDays(1)), is(0d));
        assertThat(shares(filtered, CHANGE), is(10d));
        assertThat(totalReturn(filtered), closeTo(0.21, 1e-10));
    }

    @Test
    public void anInstrumentCanLeaveTheClassification()
    {
        assign(security, 100, 0);

        var filtered = filter();

        assertThat(shares(filtered, END), is(0d));
        assertThat(totalReturn(filtered), closeTo(0, 1e-10));
    }

    @Test
    public void transactionsUseTheWeightOfTheirDate()
    {
        new PortfolioBuilder(account) //
                        .buy(security, "2020-01-03", Values.Share.factorize(4), Values.Amount.factorize(484))
                        .addTo(client);
        assign(security, 100, 50);

        var filtered = new ClientClassificationFilter(classification).filter(client);

        var buy = filtered.getPortfolios().get(1).getTransactions().stream()
                        .filter(t -> t.getDateTime().toLocalDate().equals(END)).findFirst().orElseThrow();
        assertThat(buy.getShares(), is(Values.Share.factorize(2)));
        assertThat(buy.getAmount(), is(Values.Amount.factorize(242)));
    }

    @Test
    public void theBookingIsMarkedAsWeightChange()
    {
        assign(security, 50, 100);

        var booking = filter().getPortfolios().get(0).getTransactions().stream()
                        .filter(t -> t.getType() == PortfolioTransaction.Type.DELIVERY_INBOUND
                                        && t.getDateTime().toLocalDate().equals(CHANGE))
                        .findFirst().orElseThrow();

        assertThat(booking.getAmount(), is(Values.Amount.factorize(500)));
        assertThat(booking.getNote(), is(name.abuchen.portfolio.Messages.LabelChangeOfClassificationWeight));
    }

    @Test
    public void futureChangesAreNotBooked()
    {
        assign(security, 50, LocalDate.now().plusDays(2), 100);

        assertThat(filter().getPortfolios().get(0).getTransactions().size(), is(1));
    }

    @Test
    public void theAccountBalanceFollowsItsWeight()
    {
        new AccountBuilder().addTo(client);
        account.addTransaction(new AccountTransaction(END.atStartOfDay(), "EUR", Values.Amount.factorize(100), null,
                        AccountTransaction.Type.INTEREST));
        assign(account, 50, 100);

        var filtered = filter();

        assertThat(balance(filtered, CHANGE.minusDays(1)), is(500d));
        assertThat(balance(filtered, CHANGE), is(1000d));
        assertThat(balance(filtered, END), is(1100d));
        assertThat(totalReturn(filtered), closeTo(0.1, 1e-10));
    }

    @Test
    public void aLowerAccountWeightIsNeitherGainNorLoss()
    {
        assign(account, 100, 25);

        var filtered = filter();

        assertThat(balance(filtered, CHANGE.minusDays(1)), is(250d));
        assertThat(balance(filtered, END), is(250d));
        assertThat(totalReturn(filtered), closeTo(0, 1e-10));
    }

    @Test
    public void buyingAnInstrumentOutsideTheClassificationOnlyMovesCash()
    {
        account.addTransaction(new AccountTransaction(END.atStartOfDay(), "EUR", Values.Amount.factorize(50), security,
                        AccountTransaction.Type.DIVIDENDS));
        new PortfolioBuilder(account) //
                        .buy(security, "2020-01-03", Values.Share.factorize(1), Values.Amount.factorize(121))
                        .addTo(client);
        assign(account, 100);
        assign(security, 100, 0);

        var filtered = filter();

        assertThat(filtered.getPortfolios().get(1).getTransactions().isEmpty(), is(true));
        // 1000 from the start, the dividend of 50 and the purchase of 121
        assertThat(balance(filtered, END), is(929d));
        assertThat(filtered.getAccounts().get(0).getTransactions().stream()
                        .noneMatch(t -> t.getType() == AccountTransaction.Type.DIVIDENDS), is(true));
    }

    @Test
    public void buyingFromAnAccountOutsideTheClassificationIsADelivery()
    {
        new PortfolioBuilder(account) //
                        .buy(security, "2020-01-03", Values.Share.factorize(1), Values.Amount.factorize(121))
                        .addTo(client);
        assign(account, 100, 0);
        assign(security, 100);

        var filtered = filter();

        assertThat(filtered.getPortfolios().get(1).getTransactions().get(0).getType(),
                        is(PortfolioTransaction.Type.DELIVERY_INBOUND));
        assertThat(balance(filtered, END), is(0d));
    }
}
