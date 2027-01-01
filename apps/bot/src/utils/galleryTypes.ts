import type {
  GalleryImageSyncInput as DbImage,
  GalleryPostSyncInput as DbPost,
  GalleryStoredMediaInput,
} from "@crabcraft/db/queries/bot";

export type {
  GalleryAppliedTagSyncInput as GalleryTagSyncInput,
  GalleryReactionSyncInput,
} from "@crabcraft/db/queries/bot";

// The bot has measured the image before upload. Existing database rows may
// still have unknown dimensions.
export interface GalleryStoredImage extends GalleryStoredMediaInput {
  width: number;
  height: number;
}

export type GalleryImageSyncInput = DbImage & GalleryStoredImage;
export interface GalleryPostSyncInput extends DbPost {
  images: GalleryImageSyncInput[];
}
