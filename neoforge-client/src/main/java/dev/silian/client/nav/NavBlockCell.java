package dev.silian.client.nav;

/**
 * One block coordinate operated on by a {@link NavMove#MINE},
 * {@link NavMove#MINE_TWO}, {@link NavMove#PLACE}, {@link NavMove#PILLAR},
 * {@link NavMove#BACKPLACE}, {@link NavMove#PARKOUR_PLACE} or
 * {@link NavMove#DOOR} edge.
 *
 * <p>Used by the generator, the live revalidator and the block executor so the
 * ordered operation list of one movement is passed around without arrays or
 * duplicated coordinate tuples.
 *
 * @param x block X
 * @param y block Y
 * @param z block Z
 */
record NavBlockCell(int x, int y, int z) {}
