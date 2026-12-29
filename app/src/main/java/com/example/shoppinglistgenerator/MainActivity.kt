package com.example.shoppinglistgenerator

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.example.shoppinglistgenerator.navigation.AuthGate
import com.example.shoppinglistgenerator.navigation.MainAppScreen
import com.example.shoppinglistgenerator.screen.theme.ShoppingListGeneratorTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // A Firebase hívások előtt: az AI Logic csak App Check tokennel fogad kérést
        AppCheckSetup.install()
        enableEdgeToEdge()
        setContent {
            ShoppingListGeneratorTheme {
                // Előbb bejelentkezés (Firestore szabályok), utána az app
                AuthGate {
                    MainAppScreen()
                }
            }
        }
    }
}
