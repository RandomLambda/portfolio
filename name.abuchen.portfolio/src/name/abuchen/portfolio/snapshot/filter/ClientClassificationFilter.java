package name.abuchen.portfolio.snapshot.filter;

import static name.abuchen.portfolio.snapshot.filter.ClientFilterHelper.value;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import name.abuchen.portfolio.Messages;
import name.abuchen.portfolio.model.Account;
import name.abuchen.portfolio.model.AccountTransaction;
import name.abuchen.portfolio.model.AccountTransferEntry;
import name.abuchen.portfolio.model.BuySellEntry;
import name.abuchen.portfolio.model.Classification;
import name.abuchen.portfolio.model.Classification.Assignment;
import name.abuchen.portfolio.model.Client;
import name.abuchen.portfolio.model.DatedValues;
import name.abuchen.portfolio.model.InvestmentVehicle;
import name.abuchen.portfolio.model.Portfolio;
import name.abuchen.portfolio.model.PortfolioTransaction;
import name.abuchen.portfolio.model.PortfolioTransferEntry;
import name.abuchen.portfolio.model.Security;
import name.abuchen.portfolio.model.Taxonomy.Visitor;
import name.abuchen.portfolio.model.Transaction.Unit;
import name.abuchen.portfolio.money.CurrencyConverter;
import name.abuchen.portfolio.money.Money;
import name.abuchen.portfolio.money.Values;

/**
 * Creates a Client that does only contain the securities and accounts included
 * in the specified classification. Because securities and accounts might only
 * be partially assigned to a classification, the transaction amount is adopted
 * if needed, using the weight valid on the date of the transaction. When a
 * weight changes, the difference is moved into or out of the classification.
 */
public class ClientClassificationFilter implements ClientFilter
{
    private static class CalculationState
    {
        private final Map<Account, ReadOnlyAccount> account2readonly = new HashMap<>();
        private final Map<Portfolio, ReadOnlyPortfolio> portfolio2readonly = new HashMap<>();

        private final Set<Account> categorizedAccounts = new HashSet<>();
        private final Set<Security> categorizedSecurities = new HashSet<>();
        private final Map<InvestmentVehicle, List<Assignment>> vehicle2assignments = new HashMap<>();

        public CalculationState(Classification classification)
        {
            classification.accept(new Visitor()
            {
                @Override
                public void visit(Classification classification, Assignment assignment)
                {
                    InvestmentVehicle vehicle = assignment.getInvestmentVehicle();
                    vehicle2assignments.computeIfAbsent(vehicle, v -> new ArrayList<>()).add(assignment);

                    if (vehicle instanceof Account account)
                        categorizedAccounts.add(account);
                    else if (vehicle instanceof Security security && security.getCurrencyCode() != null)
                        categorizedSecurities.add(security);
                }
            });
        }

        public boolean isCategorized(Security security, LocalDate date)
        {
            return categorizedSecurities.contains(security) && isHeld(security, date);
        }

        public boolean isCategorized(Account account, LocalDate date)
        {
            var unwrapped = account instanceof ReadOnlyAccount readOnly ? readOnly.unwrap() : account;
            return categorizedAccounts.contains(unwrapped) && isHeld(unwrapped, date);
        }

        public BigDecimal getWeight(InvestmentVehicle vehicle, LocalDate date)
        {
            return BigDecimal.valueOf(sumOfWeights(
                            vehicle instanceof ReadOnlyAccount readOnly ? readOnly.unwrap() : vehicle, date));
        }

        private int sumOfWeights(InvestmentVehicle vehicle, LocalDate date)
        {
            return vehicle2assignments.getOrDefault(vehicle, List.of()).stream().mapToInt(a -> a.getWeight(date)).sum();
        }

        /*
         * false while the history has the vehicle outside of the classification
         */
        private boolean isHeld(InvestmentVehicle vehicle, LocalDate date)
        {
            return vehicle2assignments.getOrDefault(vehicle, List.of()).stream().noneMatch(Assignment::hasHistory)
                            || sumOfWeights(vehicle, date) != 0;
        }

        /* dates up to today on which the weight differs from the day before */
        public List<LocalDate> getChangeDates(InvestmentVehicle vehicle)
        {
            var today = LocalDate.now();

            return vehicle2assignments.getOrDefault(vehicle, List.of()).stream() //
                            .flatMap(a -> a.getHistory().stream()) //
                            .map(DatedValues.Entry::validFrom) //
                            .filter(d -> !d.isAfter(today)) //
                            .distinct().sorted() //
                            .filter(d -> sumOfWeights(vehicle, d) != sumOfWeights(vehicle, d.minusDays(1))) //
                            .toList();
        }

        public ReadOnlyAccount asReadOnly(Account account)
        {
            return account2readonly.get(account);
        }

        public void putReadOnly(Account account, ReadOnlyAccount readOnlyAccount)
        {
            account2readonly.put(account, readOnlyAccount);
        }

        public ReadOnlyPortfolio asReadOnly(Portfolio portfolio)
        {
            return portfolio2readonly.get(portfolio);
        }

        public void putReadOnly(Portfolio portfolio, ReadOnlyPortfolio readOnlyPortfolio)
        {
            portfolio2readonly.put(portfolio, readOnlyPortfolio);
        }
    }

    private final Classification classification;
    private final CurrencyConverter converter;

    public ClientClassificationFilter(Classification classification)
    {
        this(classification, null);
    }

    /**
     * @param converter
     *            of the reporting currency. Without it, a weight change of an
     *            instrument in a foreign currency is valued at the exchange rate
     *            of the day it is booked instead of the day before.
     */
    public ClientClassificationFilter(Classification classification, CurrencyConverter converter)
    {
        this.classification = classification;
        this.converter = converter;
    }

    @Override
    public Client filter(Client client)
    {
        ReadOnlyClient pseudoClient = new ReadOnlyClient(client);

        CalculationState state = new CalculationState(classification);

        for (Account account : client.getAccounts())
        {
            ReadOnlyAccount pseudo = new ReadOnlyAccount(account);
            pseudoClient.internalAddAccount(pseudo);
            state.putReadOnly(account, pseudo);
        }

        for (Portfolio portfolio : client.getPortfolios())
        {
            ReadOnlyPortfolio pseudoPortfolio = new ReadOnlyPortfolio(portfolio);
            pseudoPortfolio.setReferenceAccount(state.asReadOnly(portfolio.getReferenceAccount()));
            pseudoClient.internalAddPortfolio(pseudoPortfolio);
            state.putReadOnly(portfolio, pseudoPortfolio);
        }

        for (Portfolio portfolio : client.getPortfolios())
            adaptPortfolioTransactions(state, portfolio);

        for (Account account : client.getAccounts())
            adaptAccountTransactions(state, account);

        bookWeightChanges(state, client, pseudoClient);

        for (Security security : state.categorizedSecurities)
            pseudoClient.internalAddSecurity(security);

        return pseudoClient;
    }

    private void adaptPortfolioTransactions(CalculationState state, Portfolio portfolio)
    {
        for (PortfolioTransaction t : portfolio.getTransactions())
        {
            LocalDate date = t.getDateTime().toLocalDate();

            // only transactions of securities assigned to the classification
            // are relevant when filtering
            if (!state.isCategorized(t.getSecurity(), date))
                continue;

            switch (t.getType())
            {
                case BUY:
                case SELL:
                    Account account = (Account) t.getCrossEntry().getCrossOwner(t);

                    if (!state.isCategorized(account, date))
                        addDeliveryT(state, portfolio, t,
                                        t.getType() == PortfolioTransaction.Type.BUY
                                                        ? PortfolioTransaction.Type.DELIVERY_INBOUND
                                                        : PortfolioTransaction.Type.DELIVERY_OUTBOUND,
                                        state.getWeight(t.getSecurity(), date));
                    else
                        addBuySellT(state, portfolio, t);
                    break;

                case DELIVERY_INBOUND:
                case DELIVERY_OUTBOUND:
                    addDeliveryT(state, portfolio, t, t.getType(), state.getWeight(t.getSecurity(), date));
                    break;

                case TRANSFER_OUT:
                    // handled via TRANSFER_IN
                    break;
                case TRANSFER_IN:
                    PortfolioTransferEntry entry = (PortfolioTransferEntry) t.getCrossEntry();
                    ClientFilterHelper.recreateTransfer(entry, state.asReadOnly(entry.getSourcePortfolio()),
                                    state.asReadOnly(entry.getTargetPortfolio()),
                                    state.getWeight(t.getSecurity(), date));
                    break;
                default:
                    throw new UnsupportedOperationException();
            }
        }
    }

    private void addBuySellT(CalculationState state, Portfolio portfolio, PortfolioTransaction t)
    {
        LocalDate date = t.getDateTime().toLocalDate();
        BigDecimal securityWeight = state.getWeight(t.getSecurity(), date);

        long taxes = value(t.getUnitSum(Unit.Type.TAX).getAmount(), securityWeight);
        long securityAmount = value(t.getAmount(), securityWeight);
        securityAmount = t.getType() == PortfolioTransaction.Type.BUY ? securityAmount - taxes : securityAmount + taxes;

        Account account = (Account) t.getCrossEntry().getCrossOwner(t);
        BigDecimal accountWeight = state.getWeight(account, date);
        long accountAmount = value(t.getAmount(), accountWeight);

        long commonAmount = Math.min(securityAmount, accountAmount);
        BigDecimal commonWeight = securityAmount == 0L ? securityWeight
                        : BigDecimal.valueOf(commonAmount).divide(BigDecimal.valueOf(securityAmount), Values.MC)
                                        .multiply(securityWeight, Values.MC);

        // create a buy/sell transactions with the amount shared by the account
        // assignment and the security assignment

        BuySellEntry copy = new BuySellEntry(state.asReadOnly(portfolio), state.account2readonly.get(account));
        copy.setDate(t.getDateTime());
        copy.setCurrencyCode(t.getCurrencyCode());
        copy.setSecurity(t.getSecurity());
        copy.setType(t.getType());
        copy.setNote(t.getNote());
        copy.setShares(value(t.getShares(), commonWeight));
        copy.setAmount(commonAmount);

        // copy all units (except for taxes) over to the new transaction
        t.getUnits().filter(u -> u.getType() != Unit.Type.TAX)
                        .forEach(u -> copy.getPortfolioTransaction().addUnit(value(u, commonWeight)));

        state.asReadOnly(portfolio).internalAddTransaction(copy.getPortfolioTransaction());
        state.asReadOnly(account).internalAddTransaction(copy.getAccountTransaction());

        // create a deposit or withdrawal if the account has a higher weight

        if (accountAmount - commonAmount > 0)
        {
            AccountTransaction ta = new AccountTransaction(t.getDateTime(), t.getCurrencyCode(),
                            accountAmount - commonAmount, null,
                            t.getType() == PortfolioTransaction.Type.BUY ? AccountTransaction.Type.REMOVAL
                                            : AccountTransaction.Type.DEPOSIT);

            state.asReadOnly(account).internalAddTransaction(ta);
        }

        // create a inbound or outbound delivery if the security has a higher
        // weight and therefore an additional assignment is needed

        if (securityAmount - commonAmount > 0)
        {
            PortfolioTransaction tp = new PortfolioTransaction();
            tp.setDateTime(t.getDateTime());
            tp.setCurrencyCode(t.getCurrencyCode());
            tp.setSecurity(t.getSecurity());
            tp.setNote(t.getNote());
            tp.setShares(value(t.getShares(), securityWeight.subtract(commonWeight)));
            tp.setType(t.getType() == PortfolioTransaction.Type.BUY ? PortfolioTransaction.Type.DELIVERY_INBOUND
                            : PortfolioTransaction.Type.DELIVERY_OUTBOUND);

            tp.setAmount(securityAmount - commonAmount);

            t.getUnits().filter(u -> u.getType() != Unit.Type.TAX)
                            .forEach(u -> tp.addUnit(value(u, securityWeight.subtract(commonWeight))));

            state.asReadOnly(portfolio).internalAddTransaction(tp);
        }
    }

    private void addDeliveryT(CalculationState state, Portfolio portfolio, PortfolioTransaction t,
                    PortfolioTransaction.Type targetType, BigDecimal weight)
    {
        PortfolioTransaction copy = new PortfolioTransaction();
        copy.setDateTime(t.getDateTime());
        copy.setCurrencyCode(t.getCurrencyCode());
        copy.setSecurity(t.getSecurity());
        copy.setNote(t.getNote());
        copy.setShares(value(t.getShares(), weight));
        copy.setType(targetType);

        // calculation is without taxes -> remove any taxes & adapt total
        // accordingly

        long taxes = value(t.getUnitSum(Unit.Type.TAX).getAmount(), weight);
        long amount = value(t.getAmount(), weight);

        copy.setAmount(copy.getType() == PortfolioTransaction.Type.DELIVERY_INBOUND ? amount - taxes : amount + taxes);

        // copy all units (except for taxes) over to the new transaction
        t.getUnits().filter(u -> u.getType() != Unit.Type.TAX).forEach(u -> copy.addUnit(value(u, weight)));

        state.asReadOnly(portfolio).internalAddTransaction(copy);
    }

    private AccountTransaction copyWithNote(AccountTransaction source, long amount, AccountTransaction.Type type)
    {
        AccountTransaction copy = new AccountTransaction(source.getDateTime(), source.getCurrencyCode(), amount, null,
                        type);
        copy.setNote(source.getNote());
        return copy;
    }

    private void adaptAccountTransactions(CalculationState state, Account account)
    {
        for (AccountTransaction t : account.getTransactions())
        {
            LocalDate date = t.getDateTime().toLocalDate();

            if (!state.isCategorized(account, date))
            {
                collectSecurityRelatedTx(state, account, t);
                continue;
            }

            BigDecimal accountWeight = state.getWeight(account, date);
            long amount = value(t.getAmount(), accountWeight);

            switch (t.getType())
            {
                case SELL:
                    // only if the security is not included (and therefore
                    // buy/sell transactions are handled by the
                    // #adaptPortfolioTransactions method), create a deposit or
                    // withdrawal in the account
                    if (!state.isCategorized(t.getSecurity(), date))
                        state.asReadOnly(account).internalAddTransaction(
                                        copyWithNote(t, amount, AccountTransaction.Type.DEPOSIT));
                    break;

                case BUY:
                    if (!state.isCategorized(t.getSecurity(), date))
                        state.asReadOnly(account).internalAddTransaction(
                                        copyWithNote(t, amount, AccountTransaction.Type.REMOVAL));
                    break;

                case DIVIDENDS:
                    if (!state.isCategorized(t.getSecurity(), date))
                        state.asReadOnly(account).internalAddTransaction(
                                        copyWithNote(t, amount, AccountTransaction.Type.DEPOSIT));
                    else
                        addSecurityRelatedAccountT(state, account, t);
                    break;

                case FEES_REFUND:
                    if (t.getSecurity() != null && state.isCategorized(t.getSecurity(), date))
                        addSecurityRelatedAccountT(state, account, t);
                    else if (t.getSecurity() != null)
                        state.asReadOnly(account).internalAddTransaction(
                                        copyWithNote(t, amount, AccountTransaction.Type.DEPOSIT));
                    else
                        state.asReadOnly(account).internalAddTransaction(copyWithNote(t, amount, t.getType()));
                    break;

                case FEES:
                    if (t.getSecurity() != null && state.isCategorized(t.getSecurity(), date))
                        addSecurityRelatedAccountT(state, account, t);
                    else if (t.getSecurity() != null)
                        state.asReadOnly(account).internalAddTransaction(
                                        copyWithNote(t, amount, AccountTransaction.Type.REMOVAL));
                    else
                        state.asReadOnly(account).internalAddTransaction(copyWithNote(t, amount, t.getType()));
                    break;

                case TRANSFER_IN:
                    // if the outbound account is not categorized, create a
                    // deposit right away. Otherwise a full transfer transaction
                    // is created.
                    if (!state.isCategorized((Account) t.getCrossEntry().getCrossOwner(t), date))
                        state.asReadOnly(account).internalAddTransaction(
                                        copyWithNote(t, amount, AccountTransaction.Type.DEPOSIT));
                    else
                        addTransferT(state, account, t);
                    break;

                case TRANSFER_OUT:
                    // transfer transactions are from the inbound account (see
                    // above); only if the inbound account is not categorized,
                    // then create a withdrawal transaction
                    if (!state.isCategorized((Account) t.getCrossEntry().getCrossOwner(t), date))
                        state.asReadOnly(account).internalAddTransaction(
                                        copyWithNote(t, amount, AccountTransaction.Type.REMOVAL));
                    break;

                case TAX_REFUND:
                    // taxes are never included
                    state.asReadOnly(account)
                                    .internalAddTransaction(copyWithNote(t, amount, AccountTransaction.Type.DEPOSIT));
                    break;

                case TAXES:
                    // taxes are never included
                    state.asReadOnly(account)
                                    .internalAddTransaction(copyWithNote(t, amount, AccountTransaction.Type.REMOVAL));
                    break;

                case DEPOSIT:
                case REMOVAL:
                case INTEREST:
                case INTEREST_CHARGE:
                    long taxes = value(t.getUnitSum(Unit.Type.TAX).getAmount(), accountWeight); // for INTEREST
                    state.asReadOnly(account)
                                    .internalAddTransaction(copyWithNote(t, amount + taxes, t.getType()));
                    if (taxes != 0)
                        state.asReadOnly(account).internalAddTransaction(new AccountTransaction(t.getDateTime(),
                                        t.getCurrencyCode(), taxes, null, AccountTransaction.Type.REMOVAL));
                    break;

                default:
                    throw new UnsupportedOperationException();
            }
        }
    }

    private void addSecurityRelatedAccountT(CalculationState state, Account account, AccountTransaction t)
    {
        LocalDate date = t.getDateTime().toLocalDate();
        BigDecimal accountWeight = state.getWeight(account, date);
        BigDecimal securityWeight = state.getWeight(t.getSecurity(), date);

        long taxes = value(t.getUnitSum(Unit.Type.TAX).getAmount(), securityWeight);
        long amount = value(t.getAmount(), securityWeight);

        AccountTransaction copy = new AccountTransaction(t.getDateTime(), t.getCurrencyCode(), amount + taxes,
                        t.getSecurity(), t.getType());
        copy.setNote(t.getNote());
        t.getUnits().filter(u -> u.getType() != Unit.Type.TAX).forEach(u -> copy.addUnit(value(u, securityWeight)));
        state.asReadOnly(account).internalAddTransaction(copy);

        long accountAmount = value(t.getAmount(), accountWeight);

        long delta = accountAmount - amount - taxes;

        if (delta != 0)
        {
            AccountTransaction.Type deltaType = delta > 0 ^ t.getType().isDebit() ? AccountTransaction.Type.DEPOSIT
                            : AccountTransaction.Type.REMOVAL;
            state.asReadOnly(account).internalAddTransaction(new AccountTransaction(t.getDateTime(),
                            t.getCurrencyCode(), Math.abs(delta), null, deltaType));
        }
    }

    private void addTransferT(CalculationState state, Account inboundAccount, AccountTransaction t)
    {
        Account outboundAccount = (Account) t.getCrossEntry().getCrossOwner(t);

        LocalDate date = t.getDateTime().toLocalDate();
        BigDecimal inboundWeight = state.getWeight(inboundAccount, date);
        BigDecimal outboundWeight = state.getWeight(outboundAccount, date);

        if (inboundWeight.compareTo(outboundWeight) == 0
                        && inboundWeight.compareTo(Classification.ONE_HUNDRED_PERCENT_BD) == 0)
        {
            state.asReadOnly(inboundAccount).internalAddTransaction(t);
            state.asReadOnly(outboundAccount)
                            .internalAddTransaction((AccountTransaction) t.getCrossEntry().getCrossTransaction(t));
        }
        else if (inboundWeight.compareTo(outboundWeight) == 0)
        {
            AccountTransferEntry entry = createTransferEntry((AccountTransferEntry) t.getCrossEntry(), inboundWeight);

            // entry#insert does not work with ReadOnlyAccount
            state.asReadOnly(inboundAccount).internalAddTransaction(entry.getTargetTransaction());
            state.asReadOnly(outboundAccount).internalAddTransaction(entry.getSourceTransaction());
        }
        else if (inboundWeight.compareTo(outboundWeight) < 0)
        {
            AccountTransferEntry entry = createTransferEntry((AccountTransferEntry) t.getCrossEntry(), inboundWeight);

            // entry#insert does not work with ReadOnlyAccount
            state.asReadOnly(inboundAccount).internalAddTransaction(entry.getTargetTransaction());
            state.asReadOnly(outboundAccount).internalAddTransaction(entry.getSourceTransaction());

            AccountTransaction ot = (AccountTransaction) t.getCrossEntry().getCrossTransaction(t);

            state.asReadOnly(outboundAccount)
                            .internalAddTransaction(new AccountTransaction(ot.getDateTime(), ot.getCurrencyCode(),
                                            value(ot.getAmount(), outboundWeight.subtract(inboundWeight)), null,
                                            AccountTransaction.Type.REMOVAL));
        }
        else // inboundWeight > outboundWeight
        {
            AccountTransferEntry entry = createTransferEntry((AccountTransferEntry) t.getCrossEntry(), outboundWeight);

            // entry#insert does not work with ReadOnlyAccount
            state.asReadOnly(inboundAccount).internalAddTransaction(entry.getTargetTransaction());
            state.asReadOnly(outboundAccount).internalAddTransaction(entry.getSourceTransaction());

            state.asReadOnly(inboundAccount)
                            .internalAddTransaction(new AccountTransaction(t.getDateTime(), t.getCurrencyCode(),
                                            value(t.getAmount(), inboundWeight.subtract(outboundWeight)), null,
                                            AccountTransaction.Type.DEPOSIT));
        }
    }

    private AccountTransferEntry createTransferEntry(AccountTransferEntry entry, BigDecimal weight)
    {
        AccountTransferEntry copy = new AccountTransferEntry();
        copy.setDate(entry.getSourceTransaction().getDateTime());
        copy.setNote(entry.getSourceTransaction().getNote());

        copy.getSourceTransaction().setCurrencyCode(entry.getSourceTransaction().getCurrencyCode());
        copy.getTargetTransaction().setCurrencyCode(entry.getTargetTransaction().getCurrencyCode());
        copy.getSourceTransaction().setAmount(value(entry.getSourceTransaction().getAmount(), weight));
        copy.getTargetTransaction().setAmount(value(entry.getTargetTransaction().getAmount(), weight));

        return copy;
    }

    /*
     * A change of weight is neither a gain nor a loss: what moves into or out
     * of the classification is booked at the market value of the day before.
     * Inflows are booked at the start of the day the new weight is valid,
     * outflows at the end of the day before, which is how the time-weighted
     * return counts them.
     */
    private void bookWeightChanges(CalculationState state, Client client, ReadOnlyClient pseudoClient)
    {
        for (Security security : state.categorizedSecurities)
        {
            for (LocalDate date : state.getChangeDates(security))
            {
                long price = security.getSecurityPrice(date.minusDays(1)).getValue();
                BigDecimal weight = state.getWeight(security, date);

                for (Portfolio portfolio : client.getPortfolios())
                {
                    ReadOnlyPortfolio filtered = state.asReadOnly(portfolio);
                    long delta = value(shares(portfolio, security, date), weight) - shares(filtered, security, date);

                    if (delta != 0)
                        filtered.internalAddTransaction(delivery(security, delta, price, date));
                }
            }
        }

        ReadOnlyAccount clearing = null;

        for (Account account : client.getAccounts())
        {
            ReadOnlyAccount filtered = state.asReadOnly(account);

            for (LocalDate date : state.getChangeDates(account))
            {
                LocalDateTime start = date.atStartOfDay();
                long delta = value(account.getCurrentAmount(start), state.getWeight(account, date))
                                - filtered.getCurrentAmount(start);

                if (delta == 0)
                    continue;

                if (delta > 0 && isForeign(account.getCurrencyCode()))
                {
                    if (clearing == null)
                        clearing = addClearingAccount(pseudoClient);
                    bookInflow(clearing, filtered, delta, date);
                    continue;
                }

                AccountTransaction t = new AccountTransaction(bookingTime(delta, date), account.getCurrencyCode(),
                                Math.abs(delta), null,
                                delta > 0 ? AccountTransaction.Type.DEPOSIT : AccountTransaction.Type.REMOVAL);
                t.setNote(Messages.LabelChangeOfClassificationWeight);
                filtered.internalAddTransaction(t);
            }
        }
    }

    private boolean isForeign(String currencyCode)
    {
        return converter != null && !converter.getTermCurrency().equals(currencyCode);
    }

    private ReadOnlyAccount addClearingAccount(ReadOnlyClient pseudoClient)
    {
        var account = new Account(Messages.LabelChangeOfClassificationWeight);
        account.setCurrencyCode(converter.getTermCurrency());

        var clearing = new ReadOnlyAccount(account);
        pseudoClient.internalAddAccount(clearing);
        return clearing;
    }

    /*
     * A deposit in a foreign currency would be converted at the rate of its own
     * day. So the value of the day before is deposited in the reporting currency
     * and exchanged, which leaves the difference as a currency gain.
     */
    private void bookInflow(ReadOnlyAccount clearing, ReadOnlyAccount target, long delta, LocalDate date)
    {
        var forex = Money.of(target.getCurrencyCode(), delta);
        var value = converter.convert(date.minusDays(1), forex);
        var note = Messages.LabelChangeOfClassificationWeight;

        var deposit = new AccountTransaction(date.atStartOfDay(), value.getCurrencyCode(), value.getAmount(), null,
                        AccountTransaction.Type.DEPOSIT);
        deposit.setNote(note);
        clearing.internalAddTransaction(deposit);

        var exchange = new AccountTransferEntry(clearing, target);
        exchange.setDate(date.atStartOfDay());
        exchange.setNote(note);
        exchange.getSourceTransaction().setMonetaryAmount(value);
        exchange.getTargetTransaction().setMonetaryAmount(forex);
        exchange.getSourceTransaction().addUnit(grossValue(value, forex, date.minusDays(1)));

        clearing.internalAddTransaction(exchange.getSourceTransaction());
        target.internalAddTransaction(exchange.getTargetTransaction());
    }

    private Unit grossValue(Money value, Money forex, LocalDate date)
    {
        return new Unit(Unit.Type.GROSS_VALUE, value, forex,
                        converter.getRate(date, forex.getCurrencyCode()).getValue());
    }

    private LocalDateTime bookingTime(long delta, LocalDate date)
    {
        return delta > 0 ? date.atStartOfDay() : date.minusDays(1).atTime(23, 59);
    }

    private long shares(Portfolio portfolio, Security security, LocalDate before)
    {
        LocalDateTime start = before.atStartOfDay();

        return portfolio.getTransactions().stream() //
                        .filter(t -> t.getSecurity().equals(security) && t.getDateTime().isBefore(start)) //
                        .mapToLong(t -> t.getType().isPurchase() ? t.getShares() : -t.getShares()) //
                        .sum();
    }

    private PortfolioTransaction delivery(Security security, long delta, long price, LocalDate date)
    {
        long shares = Math.abs(delta);
        long amount = BigDecimal.valueOf(shares) //
                        .movePointLeft(Values.Share.precision()) //
                        .multiply(BigDecimal.valueOf(price), Values.MC) //
                        .movePointLeft(Values.Quote.precisionDeltaToMoney()) //
                        .setScale(0, RoundingMode.HALF_UP).longValue();

        PortfolioTransaction t = new PortfolioTransaction();
        t.setType(delta > 0 ? PortfolioTransaction.Type.DELIVERY_INBOUND : PortfolioTransaction.Type.DELIVERY_OUTBOUND);
        t.setDateTime(bookingTime(delta, date));
        t.setSecurity(security);
        t.setMonetaryAmount(Money.of(security.getCurrencyCode(), amount));
        t.setShares(shares);
        t.setNote(Messages.LabelChangeOfClassificationWeight);

        // an inflow would otherwise be converted at the rate of its own day
        if (delta > 0 && isForeign(security.getCurrencyCode()))
        {
            var forex = t.getMonetaryAmount();
            var value = converter.convert(date.minusDays(1), forex);
            t.setMonetaryAmount(value);
            t.addUnit(grossValue(value, forex, date.minusDays(1)));
        }

        return t;
    }

    /* for dates on which the account is not part of the classification */
    private void collectSecurityRelatedTx(CalculationState state, Account account, AccountTransaction t)
    {
        LocalDate date = t.getDateTime().toLocalDate();

        if (t.getSecurity() == null || !state.isCategorized(t.getSecurity(), date))
            return;

        ReadOnlyAccount readOnlyAccount = state.asReadOnly(account);
        BigDecimal weight = state.getWeight(t.getSecurity(), date);

        switch (t.getType())
        {
            case DIVIDENDS:
                long taxes = value(t.getUnitSum(Unit.Type.TAX).getAmount(), weight);
                long amount = value(t.getAmount(), weight);

                AccountTransaction copy = new AccountTransaction(t.getDateTime(), t.getCurrencyCode(), amount + taxes,
                                t.getSecurity(), t.getType());
                copy.setNote(t.getNote());

                t.getUnits().filter(u -> u.getType() != Unit.Type.TAX).forEach(u -> copy.addUnit(value(u, weight)));

                readOnlyAccount.internalAddTransaction(copy);
                readOnlyAccount.internalAddTransaction(new AccountTransaction(t.getDateTime(), t.getCurrencyCode(),
                                amount + taxes, null, AccountTransaction.Type.REMOVAL));
                break;
            case FEES:
                AccountTransaction feeCopy = new AccountTransaction(t.getDateTime(), t.getCurrencyCode(),
                                value(t.getAmount(), weight), t.getSecurity(), t.getType());
                feeCopy.setNote(t.getNote());
                readOnlyAccount.internalAddTransaction(feeCopy);
                readOnlyAccount.internalAddTransaction(new AccountTransaction(t.getDateTime(), t.getCurrencyCode(),
                                value(t.getAmount(), weight), null, AccountTransaction.Type.DEPOSIT));
                break;
            case FEES_REFUND:
                AccountTransaction refundCopy = new AccountTransaction(t.getDateTime(), t.getCurrencyCode(),
                                value(t.getAmount(), weight), t.getSecurity(), t.getType());
                refundCopy.setNote(t.getNote());
                readOnlyAccount.internalAddTransaction(refundCopy);
                readOnlyAccount.internalAddTransaction(new AccountTransaction(t.getDateTime(), t.getCurrencyCode(),
                                value(t.getAmount(), weight), null, AccountTransaction.Type.REMOVAL));
                break;
            case TAXES:
            case TAX_REFUND:
                // ignore taxes when calculating performance of
                // securities
            case BUY:
            case TRANSFER_IN:
            case SELL:
            case TRANSFER_OUT:
            case DEPOSIT:
            case REMOVAL:
            case INTEREST:
            case INTEREST_CHARGE:
                // do nothing
                break;
            default:
                throw new UnsupportedOperationException();
        }
    }
}
