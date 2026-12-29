package com.example.shoppinglistgenerator.screen.shoppinglistdetail

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.shoppinglistgenerator.model.AiOpinion

/** Az AI véleménye egy kérdés-kártyán (ha van). */
@Composable
fun AiOpinionText(opinion: AiOpinion?) {
    if (opinion == null) return
    val (text, color) = when (opinion) {
        AiOpinion.SAME -> "Az AI szerint ugyanaz a termék." to ShoppingListColors.Success
        AiOpinion.MAYBE -> "Az AI szerint lehet ugyanaz (az egyik a másik általánosabb neve)." to ShoppingListColors.Primary
        AiOpinion.DIFFERENT -> "Az AI szerint különböző termékek." to ShoppingListColors.Missing
    }
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        fontWeight = FontWeight.Medium,
        color = color,
        modifier = Modifier.padding(top = 4.dp)
    )
}
