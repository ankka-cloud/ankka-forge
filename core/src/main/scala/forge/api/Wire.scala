package forge.api

import com.github.plokhotnyuk.jsoniter_scala.core.JsonValueCodec
import com.github.plokhotnyuk.jsoniter_scala.macros.{CodecMakerConfig, JsonCodecMaker}

/**
 * Codecs for what the core answers over HTTP. As ankka's own (`Codecs.make`), except that a field
 * equal to its default is still written: the page reads `"status": "pending"`, it does not infer it
 * from a field being absent.
 */
object Wire:
  inline def make[A]: JsonValueCodec[A] =
    JsonCodecMaker.make[A](
      CodecMakerConfig
        .withDiscriminatorFieldName(Some("type"))
        .withAllowRecursiveTypes(true)
        .withRequireDiscriminatorFirst(false)
        .withTransientEmpty(false)
        .withTransientNone(false)
        .withTransientDefault(false)
    )
