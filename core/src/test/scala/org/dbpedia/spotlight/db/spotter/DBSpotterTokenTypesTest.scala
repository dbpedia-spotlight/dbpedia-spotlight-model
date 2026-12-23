package org.dbpedia.spotlight.db.spotter

import java.util.Locale

import opennlp.tools.util.Span
import org.dbpedia.spotlight.db.FSASpotter
import org.dbpedia.spotlight.db.memory.MemorySurfaceFormStore
import org.dbpedia.spotlight.db.model.Stemmer
import org.dbpedia.spotlight.db.tokenize.LanguageIndependentTokenizer
import org.dbpedia.spotlight.exceptions.SurfaceFormNotFoundException
import org.dbpedia.spotlight.model._
import org.dbpedia.spotlight.util.MemoryStoreUtil.createTokenTypeStore
import org.junit.Assert.assertEquals
import org.junit.Test

import scala.collection.JavaConverters._

class DBSpotterTokenTypesTest {
  private val pt = new Locale("pt", "BR")

  // Supply a wider candidate only when testing the sub-chunk search.
  private def check(locale: Locale, input: String, names: List[String],
                    candidate: Option[Span] = None): Unit = {
    val vocabulary = input.split("[ .]+").distinct.zipWithIndex.map {
      case (word, index) => new TokenType(index + 1, word, 1)
    }
    val tokenizer = new LanguageIndependentTokenizer(
      Set.empty, new Stemmer(), locale, createTokenTypeStore(vocabulary.toList))
    val forms = new MemorySurfaceFormStore {
      override def getSurfaceForm(name: String): SurfaceForm = {
        if (!names.contains(name)) throw new SurfaceFormNotFoundException(name)
        new SurfaceForm(name, 1, 1, 1)
      }
    }
    val dictionary = FSASpotter.buildDictionaryFromIterable(names, tokenizer)
    val spotter = new FSASpotter(dictionary, forms, None, Set.empty) {
      override def generateCandidates(sentence: List[Token]): Seq[Span] =
        candidate.map(span => Seq(span)).getOrElse(super.generateCandidates(sentence))
    }
    spotter.tokenizer = tokenizer
    val spots = spotter.extract(new Text(input)).asScala.toList

    assertEquals(names, spots.map(_.surfaceForm.name))
    spots.zip(names).foreach { case (spot, name) =>
      assertEquals(input.indexOf(name), spot.textOffset)
      val types = spot.featureValue[Array[TokenType]]("token_types").get
      assertEquals(name, name.split(" ").toList, types.map(_.tokenType).toList)
    }
  }

  @Test def singlePortugueseToken(): Unit =
    check(pt, "Eu moro em Recife.", List("Recife"))

  @Test def portugueseNamesInOneSentence(): Unit =
    check(pt, "Rio de Janeiro e Recife.", List("Rio de Janeiro", "Recife"))

  @Test def accentedNameInSecondSentence(): Unit =
    check(pt, "Eu viajei. Brasília fica longe.", List("Brasília"))

  @Test def singleEnglishToken(): Unit =
    check(Locale.ENGLISH, "We visited London.", List("London"))

  @Test def compoundEnglishName(): Unit =
    check(Locale.ENGLISH, "We visited New York.", List("New York"))

  @Test def trimLeft(): Unit =
    check(Locale.ENGLISH, "We saw Greater New York", List("New York"), Some(new Span(2, 5, "m")))

  @Test def trimRight(): Unit =
    check(pt, "Visitei Rio de Janeiro ontem cedo", List("Rio de Janeiro"), Some(new Span(1, 6, "m")))

  @Test def trimOneTrailingToken(): Unit =
    check(Locale.ENGLISH, "New York today", List("New York"), Some(new Span(0, 3, "m")))

  @Test def noMatchingName(): Unit =
    check(Locale.ENGLISH, "Unknown city", Nil, Some(new Span(0, 2, "m")))
}
