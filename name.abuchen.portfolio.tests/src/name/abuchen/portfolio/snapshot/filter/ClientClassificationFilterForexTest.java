package name.abuchen.portfolio.snapshot.filter;

import static org.hamcrest.CoreMatchers.is;
import static org.hamcrest.MatcherAssert.assertThat;

import java.math.BigDecimal;
import java.time.LocalDateTime;

import org.junit.Test;

import name.abuchen.portfolio.model.Account;
import name.abuchen.portfolio.model.AccountTransaction;
import name.abuchen.portfolio.model.BuySellEntry;
import name.abuchen.portfolio.model.Classification;
import name.abuchen.portfolio.model.Classification.Assignment;
import name.abuchen.portfolio.model.Client;
import name.abuchen.portfolio.model.Portfolio;
import name.abuchen.portfolio.model.PortfolioTransaction;
import name.abuchen.portfolio.model.Security;
import name.abuchen.portfolio.model.Transaction;
import name.abuchen.portfolio.model.Transaction.Unit;
import name.abuchen.portfolio.money.CurrencyUnit;
import name.abuchen.portfolio.money.Money;
import name.abuchen.portfolio.money.Values;

/**
 * Units in a foreign currency are scaled together with the transaction and keep
 * their exchange rate.
 */
@SuppressWarnings("nls")
public class ClientClassificationFilterForexTest
{
    private static final LocalDateTime DATE = LocalDateTime.of(2020, 1, 15, 0, 0);
    private static final BigDecimal RATE = BigDecimal.valueOf(0.8);

    private static final int UNASSIGNED = -1;

    private final Client client = new Client();
    private final Account account = new Account("A");
    private final Portfolio portfolio = new Portfolio("P");
    private final Security security = new Security("S", CurrencyUnit.USD);
    private final Classification classification = new Classification("c", "C");

    public ClientClassificationFilterForexTest()
    {
        client.addAccount(account);
        portfolio.setReferenceAccount(account);
        client.addPortfolio(portfolio);
        client.addSecurity(security);
    }

    private Client filter(int weightOfAccount, int weightOfSecurity)
    {
        if (weightOfAccount != UNASSIGNED)
            classification.addAssignment(new Assignment(account, weightOfAccount));
        classification.addAssignment(new Assignment(security, weightOfSecurity));
        return new ClientClassificationFilter(classification).filter(client);
    }

    private static Unit forexUnit(Unit.Type type, long amount)
    {
        return new Unit(type, Money.of(CurrencyUnit.EUR, amount), Money.of(CurrencyUnit.USD, amount * 10 / 8), RATE);
    }

    private static void assertUnit(Transaction transaction, Unit.Type type, long amount)
    {
        var unit = transaction.getUnit(type).orElseThrow();

        assertThat(unit.getAmount(), is(Money.of(CurrencyUnit.EUR, amount)));
        assertThat(unit.getForex(), is(Money.of(CurrencyUnit.USD, amount * 10 / 8)));
        assertThat(unit.getExchangeRate(), is(RATE));
    }

    private void buy()
    {
        var entry = new BuySellEntry(portfolio, account);
        entry.setType(PortfolioTransaction.Type.BUY);
        entry.setDate(DATE);
        entry.setSecurity(security);
        entry.setShares(10 * Values.Share.factor());
        entry.setCurrencyCode(CurrencyUnit.EUR);
        entry.setAmount(880_00);
        entry.getPortfolioTransaction().addUnit(forexUnit(Unit.Type.GROSS_VALUE, 800_00));
        entry.getPortfolioTransaction().addUnit(forexUnit(Unit.Type.FEE, 80_00));
        entry.insert();
    }

    private void dividend()
    {
        var t = new AccountTransaction();
        t.setType(AccountTransaction.Type.DIVIDENDS);
        t.setDateTime(DATE);
        t.setSecurity(security);
        t.setCurrencyCode(CurrencyUnit.EUR);
        t.setAmount(72_00);
        t.addUnit(forexUnit(Unit.Type.GROSS_VALUE, 80_00));
        t.addUnit(forexUnit(Unit.Type.TAX, 8_00));
        account.addTransaction(t);
    }

    @Test
    public void testThatUnitsOfAPurchaseAreScaled()
    {
        buy();

        var result = filter(5000, 5000).getPortfolios().get(0).getTransactions().get(0);

        assertThat(result.getAmount(), is(440_00L));
        assertUnit(result, Unit.Type.GROSS_VALUE, 400_00);
        assertUnit(result, Unit.Type.FEE, 40_00);
    }

    @Test
    public void testThatUnitsOfADeliveryAreScaled()
    {
        buy();

        // the account is not assigned: the purchase turns into a delivery
        var result = filter(UNASSIGNED, 2500).getPortfolios().get(0).getTransactions().get(0);

        assertThat(result.getType(), is(PortfolioTransaction.Type.DELIVERY_INBOUND));
        assertThat(result.getAmount(), is(220_00L));
        assertUnit(result, Unit.Type.GROSS_VALUE, 200_00);
        assertUnit(result, Unit.Type.FEE, 20_00);
    }

    @Test
    public void testThatUnitsOfADividendAreScaledWithTheSecurity()
    {
        dividend();

        var result = filter(10000, 2500).getAccounts().get(0).getTransactions().stream()
                        .filter(t -> t.getType() == AccountTransaction.Type.DIVIDENDS).findFirst().orElseThrow();

        // the tax is added back to the amount
        assertThat(result.getAmount(), is(20_00L));
        assertUnit(result, Unit.Type.GROSS_VALUE, 20_00);
        assertThat(result.getUnit(Unit.Type.TAX).isPresent(), is(false));
    }

    @Test
    public void testThatEveryWeightCanBeAppliedToSmallForexAmounts()
    {
        var t = new AccountTransaction();
        t.setType(AccountTransaction.Type.DIVIDENDS);
        t.setDateTime(DATE);
        t.setSecurity(security);
        t.setCurrencyCode(CurrencyUnit.EUR);
        t.setAmount(3);
        t.addUnit(new Unit(Unit.Type.GROSS_VALUE, Money.of(CurrencyUnit.EUR, 3), Money.of(CurrencyUnit.USD, 4),
                        BigDecimal.valueOf(0.75)));
        account.addTransaction(t);

        classification.addAssignment(new Assignment(account));
        var assignment = new Assignment(security);
        classification.addAssignment(assignment);

        // rounding both sides separately must not make the unit invalid
        for (int weight = 0; weight <= Classification.ONE_HUNDRED_PERCENT; weight += 7)
        {
            assignment.setWeight(weight);
            new ClientClassificationFilter(classification).filter(client);
        }
    }
}
