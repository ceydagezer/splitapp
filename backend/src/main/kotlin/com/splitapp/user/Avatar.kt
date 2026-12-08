package com.splitapp.user

import jakarta.persistence.Column
import jakarta.persistence.Embeddable

// The avatar is a combination of choices the app knows how to draw (no uploaded photo).
@Embeddable
class Avatar(
    @Column(name = "avatar_skin", nullable = false)
    var skin: Int = 0,

    @Column(name = "avatar_hair", nullable = false)
    var hair: Int = 0,

    @Column(name = "avatar_hair_color", nullable = false, length = 7)
    var hairColor: String = "#3B2F2A",

    @Column(name = "avatar_outfit_color", nullable = false, length = 7)
    var outfitColor: String = "#4F6D7A",

    @Column(name = "avatar_accessory", nullable = false)
    var accessory: Int = 0,
)
