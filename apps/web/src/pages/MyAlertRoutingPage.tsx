import {
  ActionIcon,
  Alert,
  Badge,
  Button,
  Card,
  Center,
  Group,
  Loader,
  Modal,
  Select,
  Stack,
  Table,
  Text,
  Title,
} from '@mantine/core';
import { useForm } from '@mantine/form';
import { IconPencil, IconPlus, IconSend, IconTrash } from '@tabler/icons-react';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useParams } from 'react-router';

import { sendAlertDestinationTest } from '../api/alerts';
import { ApiError } from '../api/client';
import {
  queryKeys,
  useAlertDestinations,
  useMyAlertRouting,
  useMyOrgs,
  useProjects,
} from '../api/queries';
import {
  createMyAlertRouting,
  deleteMyAlertRouting,
  updateMyAlertRouting,
  type UserAlertRoutingMode,
  type UserAlertRoutingOverride,
} from '../api/userAlertRouting';
import { useReportSoftError } from '../lib/reportSoftError';

const ORG_WIDE_VALUE = 'org-wide';

interface DraftValues {
  /** Either {@code ORG_WIDE_VALUE} (becomes {@code null} on submit) or the project id as a string. */
  projectScope: string;
  destinationId: string;
  mode: UserAlertRoutingMode;
}

const EMPTY_DRAFT: DraftValues = {
  projectScope: ORG_WIDE_VALUE,
  destinationId: '',
  mode: 'additive',
};

export function MyAlertRoutingPage() {
  const { orgSlug } = useParams();
  const { t } = useTranslation();
  const queryClient = useQueryClient();

  const orgsQuery = useMyOrgs();
  const org = orgsQuery.data?.find((o) => o.slug === orgSlug);
  const routingQuery = useMyAlertRouting(org?.id);
  const destinationsQuery = useAlertDestinations(org?.id);
  const projectsQuery = useProjects(org?.id);

  useReportSoftError(
    Boolean(orgsQuery.data && !org && orgSlug),
    `MyAlertRoutingPage: org slug "${orgSlug}" not in user's memberships`,
  );

  // `null` = modal closed; `'new'` = creating a new override; `UserAlertRoutingOverride` = editing
  // that specific row. Single state pin so we don't have to keep two flags + a row ref in sync.
  const [editing, setEditing] = useState<UserAlertRoutingOverride | 'new' | null>(null);
  const creating = editing != null;
  const editingRow = editing && editing !== 'new' ? editing : null;
  const [error, setError] = useState<string | null>(null);
  const [banner, setBanner] = useState<{ kind: 'success' | 'error'; message: string } | null>(null);

  const form = useForm<DraftValues>({
    initialValues: EMPTY_DRAFT,
    validate: {
      destinationId: (v) => (v.trim().length === 0 ? t('myAlertRouting.errorDestination') : null),
    },
  });

  function openCreate() {
    setError(null);
    form.setValues(EMPTY_DRAFT);
    setEditing('new');
  }

  function openEdit(row: UserAlertRoutingOverride) {
    setError(null);
    form.setValues({
      projectScope: row.projectId == null ? ORG_WIDE_VALUE : String(row.projectId),
      destinationId: String(row.destinationId),
      mode: row.mode,
    });
    setEditing(row);
  }

  function close() {
    setEditing(null);
    form.reset();
    setError(null);
  }

  const saveMutation = useMutation({
    mutationFn: async (values: DraftValues) => {
      if (!org) throw new Error('org missing');
      const projectId = values.projectScope === ORG_WIDE_VALUE ? null : Number(values.projectScope);
      const body = {
        projectId,
        destinationId: Number(values.destinationId),
        mode: values.mode,
      };
      // Edit: PATCH by row id keeps the row id stable (no churn for the React-Query cache key
      // or the row's createdAt position). Create: POST upserts.
      return editingRow
        ? updateMyAlertRouting(org.id, editingRow.id, body)
        : createMyAlertRouting(org.id, body);
    },
    onSuccess: async () => {
      if (org) {
        await queryClient.invalidateQueries({ queryKey: queryKeys.myAlertRouting(org.id) });
      }
      close();
    },
    onError: (err: unknown) => {
      setError(err instanceof ApiError ? (err.problem.detail ?? err.problem.title) : String(err));
    },
  });

  const deleteMutation = useMutation({
    mutationFn: async (id: number) => {
      if (!org) throw new Error('org missing');
      return deleteMyAlertRouting(org.id, id);
    },
    onSuccess: async () => {
      if (org) {
        await queryClient.invalidateQueries({ queryKey: queryKeys.myAlertRouting(org.id) });
      }
    },
  });

  const testMutation = useMutation({
    mutationFn: async (destinationId: number) => {
      if (!org) throw new Error('org missing');
      return sendAlertDestinationTest(org.id, destinationId);
    },
    onSuccess: (result) => {
      setBanner({
        kind: 'success',
        message: t('myAlertRouting.testSent', { target: result.target }),
      });
    },
    onError: (err: unknown) => {
      setBanner({
        kind: 'error',
        message: err instanceof ApiError ? (err.problem.detail ?? err.problem.title) : String(err),
      });
    },
  });

  if (orgsQuery.isLoading) {
    return (
      <Center mih={200}>
        <Loader />
      </Center>
    );
  }

  if (!org) {
    return (
      <Stack>
        <Title order={3}>{t('myAlertRouting.title')}</Title>
        <Text c="dimmed">{t('projects.orgNotFound')}</Text>
      </Stack>
    );
  }

  // Maps for human-friendly cell rendering. Built once per render — both queries already cached
  // via React Query, so this is a cheap pass over a small array.
  const destinationsById = new Map(destinationsQuery.data?.map((d) => [d.id, d]) ?? []);
  const projectsById = new Map(projectsQuery.data?.map((p) => [p.id, p]) ?? []);

  const destinationOptions =
    destinationsQuery.data
      ?.filter((d) => d.enabled)
      .map((d) => ({ value: String(d.id), label: `${d.name} (${d.kind})` })) ?? [];

  const projectOptions = [
    { value: ORG_WIDE_VALUE, label: t('myAlertRouting.orgWide') },
    ...(projectsQuery.data?.map((p) => ({ value: String(p.id), label: p.name })) ?? []),
  ];

  return (
    <Stack>
      <Group justify="space-between">
        <Stack gap={4}>
          <Title order={3}>{t('myAlertRouting.title')}</Title>
          <Text c="dimmed" size="sm" maw={680}>
            {t('myAlertRouting.subtitle')}
          </Text>
        </Stack>
        <Button
          leftSection={<IconPlus size={16} />}
          onClick={openCreate}
          disabled={destinationOptions.length === 0}
          data-testid="my-alert-routing-new"
        >
          {t('myAlertRouting.new')}
        </Button>
      </Group>

      {destinationOptions.length === 0 && !destinationsQuery.isLoading && (
        <Alert color="yellow" variant="light">
          {t('myAlertRouting.needsDestination')}
        </Alert>
      )}

      {banner && (
        <Alert
          color={banner.kind === 'success' ? 'green' : 'red'}
          withCloseButton
          onClose={() => setBanner(null)}
        >
          {banner.message}
        </Alert>
      )}

      {routingQuery.isLoading ? (
        <Center mih={120}>
          <Loader size="sm" />
        </Center>
      ) : routingQuery.data && routingQuery.data.length === 0 ? (
        <Card withBorder padding="lg">
          <Text c="dimmed">{t('myAlertRouting.empty')}</Text>
        </Card>
      ) : (
        <Card withBorder padding={0}>
          <Table data-testid="my-alert-routing-table">
            <Table.Thead>
              <Table.Tr>
                <Table.Th>{t('myAlertRouting.colScope')}</Table.Th>
                <Table.Th>{t('myAlertRouting.colDestination')}</Table.Th>
                <Table.Th style={{ width: 130 }}>{t('myAlertRouting.colMode')}</Table.Th>
                <Table.Th style={{ width: 140, textAlign: 'right' }}>
                  {t('myAlertRouting.colActions')}
                </Table.Th>
              </Table.Tr>
            </Table.Thead>
            <Table.Tbody>
              {routingQuery.data?.map((row) => {
                const dest = destinationsById.get(row.destinationId);
                const scope =
                  row.projectId == null
                    ? t('myAlertRouting.orgWide')
                    : (projectsById.get(row.projectId)?.name ?? `#${row.projectId}`);
                return (
                  <Table.Tr key={row.id}>
                    <Table.Td>{scope}</Table.Td>
                    <Table.Td>
                      {dest ? (
                        <Group gap="xs">
                          <Text>{dest.name}</Text>
                          <Badge variant="light">{dest.kind}</Badge>
                        </Group>
                      ) : (
                        // Destination deleted out from under us — keep the row visible so the
                        // user can clean it up rather than silently dropping it. The dispatcher
                        // already handles a stale id gracefully (drops with a log).
                        <Text c="dimmed" fs="italic">
                          {t('myAlertRouting.destinationMissing', { id: row.destinationId })}
                        </Text>
                      )}
                    </Table.Td>
                    <Table.Td>
                      <Badge variant={row.mode === 'replace' ? 'filled' : 'outline'}>
                        {row.mode === 'replace'
                          ? t('myAlertRouting.modeReplace')
                          : t('myAlertRouting.modeAdditive')}
                      </Badge>
                    </Table.Td>
                    <Table.Td style={{ textAlign: 'right' }}>
                      <Group gap="xs" justify="flex-end" wrap="nowrap">
                        <ActionIcon
                          variant="subtle"
                          color="teal"
                          aria-label={t('myAlertRouting.testAria')}
                          title={t('myAlertRouting.testTip')}
                          data-testid={`my-alert-routing-test-${row.id}`}
                          onClick={() => testMutation.mutate(row.destinationId)}
                          loading={
                            testMutation.isPending && testMutation.variables === row.destinationId
                          }
                        >
                          <IconSend size={16} />
                        </ActionIcon>
                        <ActionIcon
                          variant="subtle"
                          aria-label={t('myAlertRouting.editAria')}
                          data-testid={`my-alert-routing-edit-${row.id}`}
                          onClick={() => openEdit(row)}
                        >
                          <IconPencil size={16} />
                        </ActionIcon>
                        <ActionIcon
                          variant="subtle"
                          color="red"
                          aria-label={t('myAlertRouting.deleteAria')}
                          onClick={() => deleteMutation.mutate(row.id)}
                          loading={deleteMutation.isPending && deleteMutation.variables === row.id}
                        >
                          <IconTrash size={16} />
                        </ActionIcon>
                      </Group>
                    </Table.Td>
                  </Table.Tr>
                );
              })}
            </Table.Tbody>
          </Table>
        </Card>
      )}

      <Modal
        opened={creating}
        onClose={close}
        title={t(editingRow ? 'myAlertRouting.editTitle' : 'myAlertRouting.createTitle')}
      >
        <form onSubmit={form.onSubmit((values) => saveMutation.mutate(values))}>
          <Stack>
            <Select
              label={t('myAlertRouting.scope')}
              description={t('myAlertRouting.scopeHint')}
              data={projectOptions}
              {...form.getInputProps('projectScope')}
            />
            <Select
              label={t('myAlertRouting.destination')}
              description={t('myAlertRouting.destinationHint')}
              data={destinationOptions}
              {...form.getInputProps('destinationId')}
              searchable
              required
            />
            <Select
              label={t('myAlertRouting.mode')}
              description={t('myAlertRouting.modeHint')}
              data={[
                { value: 'additive', label: t('myAlertRouting.modeAdditive') },
                { value: 'replace', label: t('myAlertRouting.modeReplace') },
              ]}
              {...form.getInputProps('mode')}
            />
            {error && (
              <Alert color="red" variant="light">
                {error}
              </Alert>
            )}
            <Group justify="flex-end">
              <Button variant="default" onClick={close}>
                {t('myAlertRouting.cancel')}
              </Button>
              <Button type="submit" loading={saveMutation.isPending}>
                {t('myAlertRouting.save')}
              </Button>
            </Group>
          </Stack>
        </form>
      </Modal>
    </Stack>
  );
}
