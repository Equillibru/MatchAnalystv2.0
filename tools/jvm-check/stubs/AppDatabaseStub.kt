package com.rk.betanalyst.data
abstract class AppDatabase {
    abstract fun apiDao(): ApiDao
    companion object { fun peek(): AppDatabase? = null }
}
