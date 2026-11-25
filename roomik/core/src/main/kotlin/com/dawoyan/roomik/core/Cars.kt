package com.dawoyan.roomik.core

/** Body shapes of cars. */
enum class CarBody { SEDAN, SUV, HATCHBACK, PICKUP, WAGON }

/** A car's make, colour and body. */
class CarLook(val brand: String, val color: Int, val body: CarBody)

/** Each car put on the plan is the next make, in its own colour and body. */
object Cars {
    val all = listOf(
        CarLook("Toyota", 0xF2F2F0, CarBody.SEDAN),
        CarLook("BMW", 0x1E2226, CarBody.SEDAN),
        CarLook("Lada Niva", 0x3E6B3A, CarBody.SUV),
        CarLook("Kia", 0xB3202A, CarBody.HATCHBACK),
        CarLook("Mercedes", 0xA9ADB2, CarBody.WAGON),
        CarLook("Ford", 0x2D4F8E, CarBody.PICKUP),
        CarLook("Nissan", 0xE07A1F, CarBody.SUV),
        CarLook("Volkswagen", 0x3B6EA5, CarBody.HATCHBACK),
        CarLook("Hyundai", 0x6B4A2E, CarBody.SEDAN),
        CarLook("Mitsubishi", 0xD9C24A, CarBody.PICKUP),
        CarLook("Opel", 0x7D2E7A, CarBody.WAGON),
        CarLook("Lexus", 0x2F4A3E, CarBody.SUV),
    )

    /** Its look: by [Item.variant] (1, 2, 3… as they were put); a car from before has 0 and goes by its id. */
    fun of(i: Item): CarLook = all[Math.floorMod((if (i.variant == 0) i.id else i.variant) - 1, all.size)]
}
