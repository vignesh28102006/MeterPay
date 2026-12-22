package dev.meterpay;

enum Plan {
    STARTER(900, 10_000, 2), PRO(2900, 50_000, 1);

    final long base, included, rate;

    Plan(long base, long included, long rate) {
        this.base = base;
        this.included = included;
        this.rate = rate;
    }

    long price(long units) {
        return Math.addExact(base, Math.multiplyExact(Math.max(0, units - included), rate));
    }
}
