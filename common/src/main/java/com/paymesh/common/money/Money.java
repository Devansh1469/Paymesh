package com.paymesh.common.money;

/**
 * An amount of money in INR, stored as whole paise (1 rupee = 100 paise).
 * Immutable and never negative. Arithmetic is overflow-safe.
 */

public record Money(long paise) implements Comparable<Money>{

    public static final Money ZERO=new Money(0);

    //compact constructor (canonical constructor by record)
    public Money{
        if (paise<0){
            throw new IllegalArgumentException("Money cannot be negative"+paise);
        }
    }

    public static Money ofPaise(long piase){
        return new Money(piase);
    }

    public static Money ofRupees(long rupees){
        return new Money(Math.multiplyExact(rupees,100L));
    }

    public Money plus(Money other){
        return new Money(Math.addExact(paise,other.paise));
    }

    public Money minus(Money other){
        return new Money(Math.subtractExact(paise,other.paise));
    }

    @Override
    public int compareTo(Money other) {
        return Long.compare(this.paise, other.paise);
    }

    @Override
    public String toString(){
        return String.format("₹%d.%02d", paise / 100, paise % 100);
    }
}