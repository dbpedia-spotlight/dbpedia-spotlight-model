package org.dbpedia.spotlight.db.spotter

import java.util.Locale

import org.dbpedia.spotlight.db.{FSASpotter, OpenNLPSpotter}
import org.dbpedia.spotlight.db.memory.{MemoryQuantizedCountStore, MemorySurfaceFormStore}
import org.dbpedia.spotlight.db.model.Stemmer
import org.dbpedia.spotlight.db.tokenize.LanguageIndependentTokenizer
import org.dbpedia.spotlight.util.MemoryStoreUtil.createTokenTypeStore
import org.dbpedia.spotlight.model.{Provenance, SurfaceForm, SurfaceFormOccurrence, Text, TokenType}
import org.junit.Assert.{assertEquals, assertSame, assertTrue}
import org.junit.Test

import scala.collection.JavaConverters._

class DBSpotterOverlapTest {
  // Overlap resolution only uses scored occurrences, not a dictionary or NLP models.
  private val spotter = new OpenNLPSpotter(None, Nil, new MemorySurfaceFormStore, Set.empty, None)

  private def mention(text: Text, name: String, score: Double, from: Int = 0): SurfaceFormOccurrence = {
    val offset = text.text.indexOf(name, from)
    require(offset >= 0, name)
    new SurfaceFormOccurrence(new SurfaceForm(name), text, offset, Provenance.Annotation, score)
  }

  private def resolve(spots: SurfaceFormOccurrence*): List[SurfaceFormOccurrence] =
    spotter.dropOverlappingSpots(spots).asScala.toList

  @Test def replacesTheRetainedMentionAfterRejectingAnIntermediatePrefix(): Unit = {
    val text = new Text("host, BBC Wildlife Specials")
    val short = mention(text, "BBC", 0.8)
    val middle = mention(text, "BBC Wildlife", 0.3)
    val full = mention(text, "BBC Wildlife Specials", 0.6)

    for (order <- List(short, middle, full).permutations) {
      assertEquals(List(full), resolve(order: _*))
    }
  }

  @Test def preservesEarlierOccurrencesWhenReplacingANestedMatch(): Unit = {
    val text = new Text("Artaxerxes III was succeeded by Artaxerxes IV Arses")
    val first = mention(text, "Artaxerxes III", 0.7)
    val short = mention(text, "Artaxerxes", 0.8, 32)
    val middle = mention(text, "Artaxerxes IV", 0.3)
    val full = mention(text, "Artaxerxes IV Arses", 0.6)

    assertEquals(List(first, full), resolve(full, first, short, middle))
  }

  @Test def replacesAfterMultipleRejectionsAtDifferentOffsets(): Unit = {
    val text = new Text("New York City Hall")
    val first = mention(text, "New York City", 0.4)
    val inner = mention(text, "York", 0.3)
    val nested = mention(text, "York City", 0.5)
    val winner = mention(text, "City Hall", 0.9)

    assertEquals(List(winner), resolve(first, inner, nested, winner))
  }

  @Test def preservesStrictScoreThresholdsInBothDirections(): Unit = {
    val text = new Text("New York")
    val first = mention(text, "New", 0.8)
    val longer = mention(text, "New York", 0.4)
    val shorter = mention(text, "York", 0.8)

    assertEquals(List(first), resolve(first, longer))
    assertEquals(List(longer), resolve(longer, shorter))
    assertEquals(List(shorter), resolve(longer, mention(text, "York", 0.81)))
  }

  @Test def keepsAdjacentAndRepeatedMentionsAndDropsExactDuplicates(): Unit = {
    val text = new Text("BBCBBC BBC")
    val first = mention(text, "BBC", 0.6)
    val adjacent = mention(text, "BBC", 0.6, 3)
    val last = mention(text, "BBC", 0.6, 7)
    val duplicate = mention(text, "BBC", 0.9)
    val result = resolve(last, first, adjacent, duplicate)

    assertEquals(List(first, adjacent, last), result)
    assertSame(first, result.head)
  }

  @Test def extractsOnlyTheWinningPrefixFromAnFsaDictionary(): Unit = {
    val tokens = List("BBC", "Wildlife", "Specials").zipWithIndex.map {
      case (word, i) => new TokenType(i + 1, word, 1)
    }
    val tokenizer = new LanguageIndependentTokenizer(Set.empty, new Stemmer(), Locale.ENGLISH,
      createTokenTypeStore(tokens))
    val forms = new MemorySurfaceFormStore
    val counts = new MemoryQuantizedCountStore
    forms.quantizedCountStore = counts
    forms.stringForID = Array("BBC", "BBC Wildlife", "BBC Wildlife Specials")
    forms.annotatedCountForID = Array(8, 3, 6).map(counts.addCount)
    forms.totalCountForID = Array.fill(3)(counts.addCount(10))
    forms.loaded()

    val dictionary = FSASpotter.buildDictionaryFromIterable(forms.stringForID.toList, tokenizer)
    val fsa = new FSASpotter(dictionary, forms, None, Set.empty)
    fsa.tokenizer = tokenizer
    val result = fsa.extract(new Text("host, BBC Wildlife Specials")).asScala

    assertEquals(List((6, "BBC Wildlife Specials")), result.map(s => (s.textOffset, s.surfaceForm.name)).toList)
  }

  @Test def handlesEmptyAndSingleInputs(): Unit = {
    val only = mention(new Text("Recife"), "Recife", 0.5)
    assertTrue(resolve().isEmpty)
    assertSame(only, resolve(only).head)
  }
}
