package name.abuchen.portfolio.snapshot.filter;

import static org.hamcrest.CoreMatchers.is;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.number.IsCloseTo.closeTo;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.Parameterized;
import org.junit.runners.Parameterized.Parameters;

import name.abuchen.portfolio.model.Account;
import name.abuchen.portfolio.model.AccountTransaction;
import name.abuchen.portfolio.model.AccountTransferEntry;
import name.abuchen.portfolio.model.BuySellEntry;
import name.abuchen.portfolio.model.Classification;
import name.abuchen.portfolio.model.Classification.Assignment;
import name.abuchen.portfolio.model.Client;
import name.abuchen.portfolio.model.Portfolio;
import name.abuchen.portfolio.model.PortfolioTransaction;
import name.abuchen.portfolio.model.PortfolioTransferEntry;
import name.abuchen.portfolio.model.Security;
import name.abuchen.portfolio.model.Taxonomy;
import name.abuchen.portfolio.model.Transaction.Unit;
import name.abuchen.portfolio.money.CurrencyUnit;
import name.abuchen.portfolio.money.Money;
import name.abuchen.portfolio.money.Values;

/**
 * Every transaction type, with accounts and security unassigned or assigned
 * with 0 / 25 / 60 / 100 %. Cash is scaled with the weight of the account,
 * holdings and trade values with the weight of the security.
 */
@RunWith(Parameterized.class)
@SuppressWarnings("nls")
public class ClientClassificationFilterMatrixTest
{
    private static final LocalDateTime DATE = LocalDateTime.of(2020, 1, 15, 0, 0);

    private static final long AMOUNT = 1_000_00;
    private static final long TAX = 40_00;
    private static final long FEE = 20_00;
    private static final long SHARES = 10 * Values.Share.factor();

    /** unassigned */
    private static final int NONE = -1;
    private static final int[] WEIGHTS = { NONE, 0, 2500, 6000, 10000 };

    private static final class Fixture
    {
        final Client client = new Client();
        final Account accountA = new Account("A");
        final Account accountB = new Account("B");
        final Portfolio portfolioA = new Portfolio("PA");
        final Portfolio portfolioB = new Portfolio("PB");
        final Security security = new Security("S", CurrencyUnit.EUR);

        Fixture()
        {
            client.addAccount(accountA);
            client.addAccount(accountB);
            portfolioA.setReferenceAccount(accountA);
            portfolioB.setReferenceAccount(accountB);
            client.addPortfolio(portfolioA);
            client.addPortfolio(portfolioB);
            client.addSecurity(security);
        }
    }

    private enum Scenario
    {
        DEPOSIT, REMOVAL, INTEREST_WITH_TAX, INTEREST_CHARGE, //
        DIVIDENDS_WITH_TAX, FEES, FEES_OF_SECURITY, FEES_REFUND, //
        FEES_REFUND_OF_SECURITY, TAXES, TAXES_OF_SECURITY, TAX_REFUND, TAX_REFUND_OF_SECURITY, //
        BUY, SELL, DELIVERY_INBOUND, DELIVERY_OUTBOUND, //
        ACCOUNT_TRANSFER, PORTFOLIO_TRANSFER;

        void book(Fixture f)
        {
            switch (this)
            {
                case DEPOSIT -> cash(f, AccountTransaction.Type.DEPOSIT, null, 0);
                case REMOVAL -> cash(f, AccountTransaction.Type.REMOVAL, null, 0);
                case INTEREST_WITH_TAX -> cash(f, AccountTransaction.Type.INTEREST, null, TAX);
                case INTEREST_CHARGE -> cash(f, AccountTransaction.Type.INTEREST_CHARGE, null, 0);
                case DIVIDENDS_WITH_TAX -> cash(f, AccountTransaction.Type.DIVIDENDS, f.security, TAX);
                case FEES -> cash(f, AccountTransaction.Type.FEES, null, 0);
                case FEES_OF_SECURITY -> cash(f, AccountTransaction.Type.FEES, f.security, 0);
                case FEES_REFUND -> cash(f, AccountTransaction.Type.FEES_REFUND, null, 0);
                case FEES_REFUND_OF_SECURITY -> cash(f, AccountTransaction.Type.FEES_REFUND, f.security, 0);
                case TAXES -> cash(f, AccountTransaction.Type.TAXES, null, 0);
                case TAXES_OF_SECURITY -> cash(f, AccountTransaction.Type.TAXES, f.security, 0);
                case TAX_REFUND -> cash(f, AccountTransaction.Type.TAX_REFUND, null, 0);
                case TAX_REFUND_OF_SECURITY -> cash(f, AccountTransaction.Type.TAX_REFUND, f.security, 0);
                case BUY -> trade(f, PortfolioTransaction.Type.BUY);
                case SELL -> trade(f, PortfolioTransaction.Type.SELL);
                case DELIVERY_INBOUND -> delivery(f, PortfolioTransaction.Type.DELIVERY_INBOUND);
                case DELIVERY_OUTBOUND -> delivery(f, PortfolioTransaction.Type.DELIVERY_OUTBOUND);
                case ACCOUNT_TRANSFER -> accountTransfer(f);
                case PORTFOLIO_TRANSFER -> portfolioTransfer(f);
                default -> throw new IllegalStateException(name());
            }
        }

        private static void cash(Fixture f, AccountTransaction.Type type, Security security, long tax)
        {
            var t = new AccountTransaction();
            t.setType(type);
            t.setDateTime(DATE);
            t.setCurrencyCode(CurrencyUnit.EUR);
            t.setAmount(AMOUNT);
            t.setSecurity(security);
            if (tax != 0)
                t.addUnit(new Unit(Unit.Type.TAX, Money.of(CurrencyUnit.EUR, tax)));
            f.accountA.addTransaction(t);
        }

        private static void trade(Fixture f, PortfolioTransaction.Type type)
        {
            var entry = new BuySellEntry(f.portfolioA, f.accountA);
            entry.setType(type);
            entry.setDate(DATE);
            entry.setSecurity(f.security);
            entry.setShares(SHARES);
            entry.setCurrencyCode(CurrencyUnit.EUR);
            entry.setAmount(AMOUNT);
            entry.getPortfolioTransaction().addUnit(new Unit(Unit.Type.FEE, Money.of(CurrencyUnit.EUR, FEE)));
            entry.getPortfolioTransaction().addUnit(new Unit(Unit.Type.TAX, Money.of(CurrencyUnit.EUR, TAX)));
            entry.insert();
        }

        private static void delivery(Fixture f, PortfolioTransaction.Type type)
        {
            var t = new PortfolioTransaction();
            t.setType(type);
            t.setDateTime(DATE);
            t.setSecurity(f.security);
            t.setShares(SHARES);
            t.setCurrencyCode(CurrencyUnit.EUR);
            t.setAmount(AMOUNT);
            t.addUnit(new Unit(Unit.Type.FEE, Money.of(CurrencyUnit.EUR, FEE)));
            t.addUnit(new Unit(Unit.Type.TAX, Money.of(CurrencyUnit.EUR, TAX)));
            f.portfolioA.addTransaction(t);
        }

        private static void accountTransfer(Fixture f)
        {
            var entry = new AccountTransferEntry(f.accountA, f.accountB);
            entry.setDate(DATE);
            entry.setAmount(AMOUNT);
            entry.getSourceTransaction().setCurrencyCode(CurrencyUnit.EUR);
            entry.getTargetTransaction().setCurrencyCode(CurrencyUnit.EUR);
            entry.insert();
        }

        private static void portfolioTransfer(Fixture f)
        {
            var entry = new PortfolioTransferEntry(f.portfolioA, f.portfolioB);
            entry.setDate(DATE);
            entry.setSecurity(f.security);
            entry.setShares(SHARES);
            entry.setAmount(AMOUNT);
            entry.setCurrencyCode(CurrencyUnit.EUR);
            entry.insert();
        }
    }

    @Parameters(name = "{0}: account A {1}, account B {2}, security {3}")
    public static Collection<Object[]> data()
    {
        var data = new ArrayList<Object[]>();
        for (var scenario : Scenario.values())
            for (int accountA : WEIGHTS)
                for (int accountB : scenario == Scenario.ACCOUNT_TRANSFER ? WEIGHTS : new int[] { NONE })
                    for (int security : WEIGHTS)
                        data.add(new Object[] { scenario, accountA, accountB, security });
        return data;
    }

    private final Scenario scenario;
    private final int weightA;
    private final int weightB;
    private final int weightSecurity;

    public ClientClassificationFilterMatrixTest(Scenario scenario, int weightA, int weightB, int weightSecurity)
    {
        this.scenario = scenario;
        this.weightA = weightA;
        this.weightB = weightB;
        this.weightSecurity = weightSecurity;
    }

    @Test
    public void testFilterRules()
    {
        var f = new Fixture();
        scenario.book(f);

        var classification = classification(f);
        var sourceTransactions = describe(f.client);

        var result = new ClientClassificationFilter(classification).filter(f.client);

        // cash is scaled with the weight of the account
        for (int ii = 0; ii < 2; ii++)
        {
            var source = f.client.getAccounts().get(ii);
            var filtered = result.getAccounts().get(ii);
            assertThat("cash of " + source.getName(), balance(filtered),
                            is(scale(balance(source), ii == 0 ? weightA : weightB)));
        }

        // income is booked before taxes, the taxes are withdrawn separately
        if (scenario == Scenario.INTEREST_WITH_TAX)
            assertThat("interest", sum(result, AccountTransaction.Type.INTEREST),
                            is(scale(AMOUNT, weightA) + scale(TAX, weightA)));
        if (scenario == Scenario.DIVIDENDS_WITH_TAX)
            assertThat("dividend", sum(result, AccountTransaction.Type.DIVIDENDS),
                            is(scale(AMOUNT, weightSecurity) + scale(TAX, weightSecurity)));

        // holdings are scaled with the weight of the security
        for (int ii = 0; ii < 2; ii++)
        {
            var source = f.client.getPortfolios().get(ii).getTransactions();
            var filtered = result.getPortfolios().get(ii).getTransactions();

            assertThat("shares", (double) netShares(filtered), closeTo(scale(netShares(source), weightSecurity), 1));
            assertThat("value without taxes", netValueWithoutTax(filtered),
                            is(scale(netValueWithoutTax(source), weightSecurity)));
            assertThat("fees", (double) units(filtered, Unit.Type.FEE),
                            closeTo(scale(units(source, Unit.Type.FEE), weightSecurity), 1));
        }

        // no taxes on securities, except between two included portfolios
        if (scenario != Scenario.PORTFOLIO_TRANSFER)
            result.getPortfolios().forEach(p -> assertThat(units(p.getTransactions(), Unit.Type.TAX), is(0L)));

        // the security is only part of the result if it is assigned
        assertThat(result.getSecurities().size(), is(weightSecurity == NONE ? 0 : 1));

        // filtering must neither change the source nor depend on former runs
        assertThat(describe(f.client), is(sourceTransactions));
        assertThat(describe(new ClientClassificationFilter(classification).filter(f.client)), is(describe(result)));
    }

    private Classification classification(Fixture f)
    {
        var taxonomy = new Taxonomy("T");
        var root = new Classification("root", "Root");
        taxonomy.setRootNode(root);
        var classification = new Classification(root, "c", "C");
        root.addChild(classification);
        f.client.addTaxonomy(taxonomy);

        if (weightA != NONE)
            classification.addAssignment(new Assignment(f.accountA, weightA));
        if (weightB != NONE)
            classification.addAssignment(new Assignment(f.accountB, weightB));
        if (weightSecurity != NONE)
            classification.addAssignment(new Assignment(f.security, weightSecurity));

        return classification;
    }

    private static long scale(long value, int weight)
    {
        return weight == NONE ? 0 : value * weight / Classification.ONE_HUNDRED_PERCENT;
    }

    private static long balance(Account account)
    {
        return account.getTransactions().stream().mapToLong(t -> t.getType().isDebit() ? -t.getAmount() : t.getAmount())
                        .sum();
    }

    private static long sum(Client client, AccountTransaction.Type type)
    {
        return client.getAccounts().stream().flatMap(a -> a.getTransactions().stream()) //
                        .filter(t -> t.getType() == type).mapToLong(t -> t.getAmount()).sum();
    }

    private static long netShares(List<PortfolioTransaction> transactions)
    {
        return transactions.stream().mapToLong(t -> t.getType().isPurchase() ? t.getShares() : -t.getShares()).sum();
    }

    private static long netValueWithoutTax(List<PortfolioTransaction> transactions)
    {
        return transactions.stream().mapToLong(t -> {
            var tax = t.getUnitSum(Unit.Type.TAX).getAmount();
            // a transfer is booked with its amount on both sides
            if (t.getType() == PortfolioTransaction.Type.TRANSFER_IN)
                return t.getAmount();
            if (t.getType() == PortfolioTransaction.Type.TRANSFER_OUT)
                return -t.getAmount();
            return t.getType().isPurchase() ? t.getAmount() - tax : -(t.getAmount() + tax);
        }).sum();
    }

    private static long units(List<PortfolioTransaction> transactions, Unit.Type type)
    {
        return transactions.stream().mapToLong(t -> t.getUnitSum(type).getAmount()).sum();
    }

    private static List<String> describe(Client client)
    {
        var answer = new ArrayList<String>();
        client.getAccounts().forEach(a -> a.getTransactions().forEach(t -> answer.add(a.getName() + " " + t.getType()
                        + " " + t.getAmount() + " "
                        + t.getUnits().map(u -> u.getType() + "=" + u.getAmount().getAmount()).sorted().toList())));
        client.getPortfolios().forEach(p -> p.getTransactions().forEach(t -> answer.add(p.getName() + " " + t.getType()
                        + " " + t.getAmount() + " " + t.getShares() + " "
                        + t.getUnits().map(u -> u.getType() + "=" + u.getAmount().getAmount()).sorted().toList())));
        return answer;
    }
}
