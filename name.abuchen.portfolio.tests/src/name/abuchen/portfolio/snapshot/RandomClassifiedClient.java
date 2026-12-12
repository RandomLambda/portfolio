package name.abuchen.portfolio.snapshot;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import name.abuchen.portfolio.model.Account;
import name.abuchen.portfolio.model.AccountTransaction;
import name.abuchen.portfolio.model.AccountTransferEntry;
import name.abuchen.portfolio.model.BuySellEntry;
import name.abuchen.portfolio.model.Classification;
import name.abuchen.portfolio.model.Classification.Assignment;
import name.abuchen.portfolio.model.Client;
import name.abuchen.portfolio.model.InvestmentVehicle;
import name.abuchen.portfolio.model.Portfolio;
import name.abuchen.portfolio.model.PortfolioTransaction;
import name.abuchen.portfolio.model.PortfolioTransferEntry;
import name.abuchen.portfolio.model.Security;
import name.abuchen.portfolio.model.SecurityPrice;
import name.abuchen.portfolio.model.Taxonomy;
import name.abuchen.portfolio.model.Transaction.Unit;
import name.abuchen.portfolio.money.CurrencyUnit;
import name.abuchen.portfolio.money.Money;
import name.abuchen.portfolio.money.Values;

/**
 * Reproducible random clients with all transaction types. Holdings never become
 * negative.
 */
@SuppressWarnings("nls")
public class RandomClassifiedClient
{
    public static final LocalDate START = LocalDate.of(2020, 1, 1);
    public static final LocalDate END = LocalDate.of(2022, 1, 1);
    public static final int TRANSACTIONS = 80;

    public final Client client = new Client();
    public final Taxonomy taxonomy = new Taxonomy("Random");
    public final List<Classification> classifications = new ArrayList<>();

    private final Random random;

    public RandomClassifiedClient(long seed, boolean withTaxes)
    {
        this.random = new Random(seed);

        client.setBaseCurrency(CurrencyUnit.EUR);

        for (var name : List.of("A", "B"))
        {
            var account = new Account(name);
            client.addAccount(account);
            var portfolio = new Portfolio("P" + name);
            portfolio.setReferenceAccount(account);
            client.addPortfolio(portfolio);
        }

        for (var name : List.of("X", "Y", "Z"))
        {
            var security = new Security(name, CurrencyUnit.EUR);
            var price = Values.Quote.factorize(50 + random.nextInt(100));
            for (var date = START; !date.isAfter(END); date = date.plusDays(7))
            {
                price = Math.max(Values.Quote.factorize(10), price + (random.nextInt(11) - 5) * Values.Quote.factor());
                security.addPrice(new SecurityPrice(date, price));
            }
            client.addSecurity(security);
        }

        var root = new Classification("root", "Root");
        taxonomy.setRootNode(root);
        for (var name : List.of("one", "two", "three"))
        {
            var classification = new Classification(root, name, name);
            root.addChild(classification);
            classifications.add(classification);
        }
        client.addTaxonomy(taxonomy);

        createTransactions(withTaxes);
    }

    /** all accounts and securities */
    public List<InvestmentVehicle> vehicles()
    {
        var answer = new ArrayList<InvestmentVehicle>(client.getAccounts());
        answer.addAll(client.getSecurities());
        return answer;
    }

    /** every vehicle is distributed over the three classifications to 100% */
    public RandomClassifiedClient assignCompletely()
    {
        for (var vehicle : vehicles())
        {
            var first = random.nextInt(Classification.ONE_HUNDRED_PERCENT + 1);
            var second = random.nextInt(Classification.ONE_HUNDRED_PERCENT - first + 1);
            assign(0, vehicle, first);
            assign(1, vehicle, second);
            assign(2, vehicle, Classification.ONE_HUNDRED_PERCENT - first - second);
        }
        return this;
    }

    /** vehicles are partially assigned, some not at all */
    public RandomClassifiedClient assignPartially()
    {
        for (var vehicle : vehicles())
        {
            if (random.nextInt(4) == 0)
                continue;
            var first = random.nextInt(Classification.ONE_HUNDRED_PERCENT + 1);
            assign(0, vehicle, first);
            if (random.nextBoolean())
                assign(1, vehicle, random.nextInt(Classification.ONE_HUNDRED_PERCENT - first + 1));
        }
        return this;
    }

    private void assign(int classification, InvestmentVehicle vehicle, int weight)
    {
        classifications.get(classification).addAssignment(new Assignment(vehicle, weight));
    }

    private void createTransactions(boolean withTaxes)
    {
        long[][] holdings = new long[2][3];

        for (int ii = 0; ii < TRANSACTIONS; ii++)
        {
            var date = START.plusDays(ii * 9L).atStartOfDay();
            var a = random.nextInt(2);
            var s = random.nextInt(3);
            var account = client.getAccounts().get(a);
            var portfolio = client.getPortfolios().get(a);
            var security = client.getSecurities().get(s);

            var shares = (1 + random.nextInt(50)) * (long) Values.Share.factor();
            var amount = shares / Values.Share.factor()
                            * (security.getSecurityPrice(date.toLocalDate()).getValue() / Values.Quote.factorToMoney());
            long fee = random.nextInt(2000);
            long tax = withTaxes ? random.nextInt(2000) : 0;

            // start with something to sell
            var kind = ii < 6 ? 0 : random.nextInt(10);

            if (kind == 0)
            {
                trade(PortfolioTransaction.Type.BUY, portfolio, account, security, date, shares, amount + fee + tax,
                                fee, tax);
                holdings[a][s] += shares;
            }
            else if (kind == 1 && holdings[a][s] > 0)
            {
                var sold = Math.min(shares, holdings[a][s]);
                var value = sold / Values.Share.factor() * 100_00;
                trade(PortfolioTransaction.Type.SELL, portfolio, account, security, date, sold,
                                Math.max(0, value - fee - tax), fee, tax);
                holdings[a][s] -= sold;
            }
            else if (kind == 2)
            {
                delivery(PortfolioTransaction.Type.DELIVERY_INBOUND, portfolio, security, date, shares, amount);
                holdings[a][s] += shares;
            }
            else if (kind == 3 && holdings[a][s] > 0)
            {
                var delivered = Math.min(shares, holdings[a][s]);
                delivery(PortfolioTransaction.Type.DELIVERY_OUTBOUND, portfolio, security, date, delivered,
                                delivered / Values.Share.factor() * 100_00);
                holdings[a][s] -= delivered;
            }
            else if (kind == 4 && holdings[a][s] > 0)
            {
                var moved = Math.min(shares, holdings[a][s]);
                var entry = new PortfolioTransferEntry(portfolio, client.getPortfolios().get(1 - a));
                entry.setDate(date);
                entry.setSecurity(security);
                entry.setShares(moved);
                entry.setAmount(moved / Values.Share.factor() * 100_00);
                entry.setCurrencyCode(CurrencyUnit.EUR);
                entry.insert();
                holdings[a][s] -= moved;
                holdings[1 - a][s] += moved;
            }
            else if (kind == 5)
            {
                var entry = new AccountTransferEntry(account, client.getAccounts().get(1 - a));
                entry.setDate(date);
                entry.setAmount(1 + random.nextInt(100_000));
                entry.getSourceTransaction().setCurrencyCode(CurrencyUnit.EUR);
                entry.getTargetTransaction().setCurrencyCode(CurrencyUnit.EUR);
                entry.insert();
            }
            else if (kind == 6)
            {
                cash(account, AccountTransaction.Type.DIVIDENDS, security, date, 1 + random.nextInt(100_000), tax);
            }
            else
            {
                var types = withTaxes ? List.of(AccountTransaction.Type.DEPOSIT, AccountTransaction.Type.REMOVAL,
                                AccountTransaction.Type.INTEREST, AccountTransaction.Type.INTEREST_CHARGE,
                                AccountTransaction.Type.FEES, AccountTransaction.Type.FEES_REFUND,
                                AccountTransaction.Type.TAXES, AccountTransaction.Type.TAX_REFUND)
                                : List.of(AccountTransaction.Type.DEPOSIT, AccountTransaction.Type.REMOVAL,
                                                AccountTransaction.Type.INTEREST,
                                                AccountTransaction.Type.INTEREST_CHARGE, AccountTransaction.Type.FEES,
                                                AccountTransaction.Type.FEES_REFUND);
                var type = types.get(random.nextInt(types.size()));
                var ofSecurity = (type == AccountTransaction.Type.FEES || type == AccountTransaction.Type.FEES_REFUND)
                                && random.nextBoolean();
                cash(account, type, ofSecurity ? security : null, date, 1 + random.nextInt(100_000), 0);
            }
        }
    }

    private void trade(PortfolioTransaction.Type type, Portfolio portfolio, Account account, Security security,
                    LocalDateTime date, long shares, long amount, long fee, long tax)
    {
        var entry = new BuySellEntry(portfolio, account);
        entry.setType(type);
        entry.setDate(date);
        entry.setSecurity(security);
        entry.setShares(shares);
        entry.setCurrencyCode(CurrencyUnit.EUR);
        entry.setAmount(amount);
        if (fee != 0)
            entry.getPortfolioTransaction().addUnit(new Unit(Unit.Type.FEE, Money.of(CurrencyUnit.EUR, fee)));
        if (tax != 0)
            entry.getPortfolioTransaction().addUnit(new Unit(Unit.Type.TAX, Money.of(CurrencyUnit.EUR, tax)));
        entry.insert();
    }

    private void delivery(PortfolioTransaction.Type type, Portfolio portfolio, Security security, LocalDateTime date,
                    long shares, long amount)
    {
        var t = new PortfolioTransaction();
        t.setType(type);
        t.setDateTime(date);
        t.setSecurity(security);
        t.setShares(shares);
        t.setCurrencyCode(CurrencyUnit.EUR);
        t.setAmount(amount);
        portfolio.addTransaction(t);
    }

    private void cash(Account account, AccountTransaction.Type type, Security security, LocalDateTime date, long amount,
                    long tax)
    {
        var t = new AccountTransaction();
        t.setType(type);
        t.setDateTime(date);
        t.setCurrencyCode(CurrencyUnit.EUR);
        t.setAmount(amount);
        t.setSecurity(security);
        if (tax != 0)
            t.addUnit(new Unit(Unit.Type.TAX, Money.of(CurrencyUnit.EUR, tax)));
        account.addTransaction(t);
    }
}
